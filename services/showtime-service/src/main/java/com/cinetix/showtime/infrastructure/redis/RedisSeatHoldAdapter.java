package com.cinetix.showtime.infrastructure.redis;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Seat holds in Redis. Every check-and-write runs as one Lua script, so holds are all-or-nothing
 * and releases only ever delete holds owned by the caller.
 * <p>
 * Seat key: {@code cinetix:seat:{showtimeId}:seatId} → bookingId.
 * Booking index: {@code cinetix:booking:bookingId:seats:{showtimeId}} → set of seat ids.
 * The {@code {showtimeId}} hash tag keeps a showtime's keys in one cluster slot, which Lua requires.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class RedisSeatHoldAdapter {

    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> HOLD = script("redis/hold_seats.lua");
    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> RELEASE = script("redis/release_seats.lua");
    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> FORCE_RELEASE = script("redis/force_release.lua");

    private static final Pattern SEAT_KEY = Pattern.compile("cinetix:seat:\\{([^}]+)}:(.+)");

    private final StringRedisTemplate redis;

    public record HoldResult(boolean success, List<String> unavailableSeats, Instant expiresAt) {
        public static HoldResult success(Instant at)         { return new HoldResult(true, List.of(), at); }
        public static HoldResult failure(List<String> seats) { return new HoldResult(false, seats, null); }
    }

    public HoldResult holdSeats(UUID showtimeId, List<UUID> seatIds, UUID bookingId, int ttlSeconds) {
        List<String> keys = new ArrayList<>(seatKeys(showtimeId, seatIds));
        keys.add(bookingSeatsKey(bookingId, showtimeId));
        String[] args = Stream.concat(
                Stream.of(bookingId.toString(), String.valueOf(ttlSeconds * 1000L)),
                seatIds.stream().map(UUID::toString))
            .toArray(String[]::new);

        List<String> conflicts = run(HOLD, keys, args);
        if (!conflicts.isEmpty()) {
            log.info("Hold rejected: showtimeId={} bookingId={} conflicts={}", showtimeId, bookingId, conflicts);
            return HoldResult.failure(conflicts);
        }
        log.info("Held {} seats for bookingId={} showtimeId={} ttl={}s", seatIds.size(), bookingId, showtimeId, ttlSeconds);
        return HoldResult.success(Instant.now().plusSeconds(ttlSeconds));
    }

    /** Returns the seats that were actually released (holds owned by another booking are left alone). */
    public List<UUID> releaseSeats(UUID showtimeId, List<UUID> seatIds, UUID bookingId) {
        List<String> keys = new ArrayList<>(seatKeys(showtimeId, seatIds));
        keys.add(bookingSeatsKey(bookingId, showtimeId));
        String[] args = Stream.concat(Stream.of(bookingId.toString()), seatIds.stream().map(UUID::toString))
            .toArray(String[]::new);

        List<UUID> released = toUuids(run(RELEASE, keys, args));
        log.info("Released {}/{} seats for bookingId={} showtimeId={}", released.size(), seatIds.size(), bookingId, showtimeId);
        return released;
    }

    public List<UUID> forceReleaseByBooking(UUID bookingId, UUID showtimeId) {
        List<UUID> released = toUuids(run(FORCE_RELEASE, List.of(bookingSeatsKey(bookingId, showtimeId)),
            bookingId.toString(), seatKeyPrefix(showtimeId)));
        log.info("Force released {} seats for bookingId={}", released.size(), bookingId);
        return released;
    }

    /** Read-only check; the guarded DB update is the final authority on who gets a seat. */
    public List<UUID> seatsHeldByOthers(UUID showtimeId, List<UUID> seatIds, UUID bookingId) {
        List<String> holders = redis.opsForValue().multiGet(seatKeys(showtimeId, seatIds));
        List<UUID> heldByOthers = new ArrayList<>();
        for (int i = 0; i < seatIds.size(); i++) {
            String holder = holders == null ? null : holders.get(i);
            if (holder != null && !holder.equals(bookingId.toString())) heldByOthers.add(seatIds.get(i));
        }
        return heldByOthers;
    }

    /** Seats among {@code seatIds} that currently have a live hold (by any booking). */
    public Set<UUID> heldSeats(UUID showtimeId, List<UUID> seatIds) {
        if (seatIds.isEmpty()) return Set.of();
        List<String> holders = redis.opsForValue().multiGet(seatKeys(showtimeId, seatIds));
        Set<UUID> held = new HashSet<>();
        for (int i = 0; i < seatIds.size(); i++) {
            if (holders != null && holders.get(i) != null) held.add(seatIds.get(i));
        }
        return held;
    }

    public String getHolder(UUID showtimeId, UUID seatId) {
        return redis.opsForValue().get(seatKeyPrefix(showtimeId) + seatId);
    }

    public record SeatKey(UUID showtimeId, UUID seatId) {}

    /** Reverses {@link #seatKeyPrefix}; any other key (or a malformed one) yields empty. */
    public static Optional<SeatKey> parseSeatKey(String key) {
        Matcher m = SEAT_KEY.matcher(key);
        if (!m.matches()) return Optional.empty();
        try {
            return Optional.of(new SeatKey(UUID.fromString(m.group(1)), UUID.fromString(m.group(2))));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    @SuppressWarnings("unchecked")
    private List<String> run(@SuppressWarnings("rawtypes") RedisScript<List> script, List<String> keys, String... args) {
        List<String> result = redis.execute(script, keys, (Object[]) args);
        return result == null ? List.of() : result;
    }

    private static List<String> seatKeys(UUID showtimeId, List<UUID> seatIds) {
        String prefix = seatKeyPrefix(showtimeId);
        return seatIds.stream().map(id -> prefix + id).toList();
    }

    private static String seatKeyPrefix(UUID showtimeId) {
        return "cinetix:seat:{" + showtimeId + "}:";
    }

    private static String bookingSeatsKey(UUID bookingId, UUID showtimeId) {
        return "cinetix:booking:" + bookingId + ":seats:{" + showtimeId + "}";
    }

    private static List<UUID> toUuids(List<String> ids) {
        return ids.stream().map(UUID::fromString).toList();
    }

    @SuppressWarnings("rawtypes")
    private static RedisScript<List> script(String path) {
        return RedisScript.of(new ClassPathResource(path), List.class);
    }
}
