package com.cinetix.showtime.infrastructure.redis;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.PatternTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

/** Runs the Lua scripts against a real Redis. Skipped without Docker. */
@Testcontainers(disabledWithoutDocker = true)
class RedisSeatHoldAdapterTest {

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    static LettuceConnectionFactory connectionFactory;
    static StringRedisTemplate redis;

    RedisSeatHoldAdapter adapter;
    UUID showtime;

    @BeforeAll
    static void connect() {
        connectionFactory = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        connectionFactory.afterPropertiesSet();
        connectionFactory.start();
        redis = new StringRedisTemplate(connectionFactory);
    }

    @AfterAll
    static void disconnect() {
        connectionFactory.destroy();
    }

    @BeforeEach
    void setUp() {
        redis.getConnectionFactory().getConnection().serverCommands().flushAll();
        adapter = new RedisSeatHoldAdapter(redis);
        showtime = UUID.randomUUID();
    }

    @Test
    @Timeout(30)
    void fiftyConcurrentHoldsOnOneSeat_exactlyOneWins() throws Exception {
        UUID seat = UUID.randomUUID();
        List<UUID> bookings = new ArrayList<>();
        for (int i = 0; i < 50; i++) bookings.add(UUID.randomUUID());

        List<Boolean> results = runConcurrently(bookings.stream()
            .<Callable<Boolean>>map(b -> () -> adapter.holdSeats(showtime, List.of(seat), b, 600).success())
            .toList());

        assertThat(results).filteredOn(Boolean::booleanValue).hasSize(1);
        assertThat(bookings).contains(UUID.fromString(adapter.getHolder(showtime, seat)));
    }

    @RepeatedTest(20)
    @Timeout(30)
    void overlappingSelections_neverBothSucceed() throws Exception {
        UUID s1 = UUID.randomUUID(), s2 = UUID.randomUUID(), s3 = UUID.randomUUID();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();

        List<Boolean> results = runConcurrently(List.of(
            () -> adapter.holdSeats(showtime, List.of(s1, s2), a, 600).success(),
            () -> adapter.holdSeats(showtime, List.of(s2, s3), b, 600).success()));

        assertThat(results).filteredOn(Boolean::booleanValue).hasSize(1);
        String winner = adapter.getHolder(showtime, s2);
        if (winner.equals(a.toString())) {
            assertThat(adapter.getHolder(showtime, s3)).as("loser must not keep partial holds").isNull();
        } else {
            assertThat(adapter.getHolder(showtime, s1)).as("loser must not keep partial holds").isNull();
        }
    }

    @Test
    void hold_isAllOrNothing() {
        UUID free = UUID.randomUUID(), taken = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        adapter.holdSeats(showtime, List.of(taken), other, 600);

        RedisSeatHoldAdapter.HoldResult result = adapter.holdSeats(showtime, List.of(free, taken), UUID.randomUUID(), 600);

        assertThat(result.success()).isFalse();
        assertThat(result.unavailableSeats()).containsExactly(taken.toString());
        assertThat(adapter.getHolder(showtime, free)).isNull();
    }

    @Test
    void hold_retriedBySameBooking_succeedsAndRefreshesTtl() {
        UUID seat = UUID.randomUUID(), booking = UUID.randomUUID();
        adapter.holdSeats(showtime, List.of(seat), booking, 5);

        RedisSeatHoldAdapter.HoldResult retry = adapter.holdSeats(showtime, List.of(seat), booking, 600);

        assertThat(retry.success()).isTrue();
        assertThat(redis.getExpire("cinetix:seat:{" + showtime + "}:" + seat, SECONDS)).isGreaterThan(5);
    }

    @Test
    void release_onlyDeletesHoldsOwnedByTheBooking() {
        UUID mine = UUID.randomUUID(), theirs = UUID.randomUUID();
        UUID me = UUID.randomUUID(), other = UUID.randomUUID();
        adapter.holdSeats(showtime, List.of(mine), me, 600);
        adapter.holdSeats(showtime, List.of(theirs), other, 600);

        List<UUID> released = adapter.releaseSeats(showtime, List.of(mine, theirs), me);

        assertThat(released).containsExactly(mine);
        assertThat(adapter.getHolder(showtime, theirs)).isEqualTo(other.toString());
    }

    @Test
    void forceRelease_releasesOnlySeatsStillHeldByTheBooking() {
        UUID s1 = UUID.randomUUID(), s2 = UUID.randomUUID();
        UUID me = UUID.randomUUID(), other = UUID.randomUUID();
        adapter.holdSeats(showtime, List.of(s1, s2), me, 600);
        // s2's hold expires and another booking grabs it before the force release runs.
        redis.delete("cinetix:seat:{" + showtime + "}:" + s2);
        adapter.holdSeats(showtime, List.of(s2), other, 600);

        List<UUID> released = adapter.forceReleaseByBooking(me, showtime);

        assertThat(released).containsExactly(s1);
        assertThat(adapter.getHolder(showtime, s2)).isEqualTo(other.toString());
    }

    @Test
    void seatsHeldByOthers_ignoresOwnAndFreeSeats() {
        UUID mine = UUID.randomUUID(), theirs = UUID.randomUUID(), free = UUID.randomUUID();
        UUID me = UUID.randomUUID();
        adapter.holdSeats(showtime, List.of(mine), me, 600);
        adapter.holdSeats(showtime, List.of(theirs), UUID.randomUUID(), 600);

        assertThat(adapter.seatsHeldByOthers(showtime, List.of(mine, theirs, free), me)).containsExactly(theirs);
    }

    @Test
    void heldSeats_reportsHoldsByAnyBooking() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), free = UUID.randomUUID();
        adapter.holdSeats(showtime, List.of(a), UUID.randomUUID(), 600);
        adapter.holdSeats(showtime, List.of(b), UUID.randomUUID(), 600);

        assertThat(adapter.heldSeats(showtime, List.of(a, b, free))).containsExactlyInAnyOrder(a, b);
        assertThat(adapter.heldSeats(showtime, List.of())).isEmpty();
    }

    @Test
    @Timeout(15)
    void expiredHold_publishesAKeyeventThatParsesBackToTheSeat() throws Exception {
        redis.getConnectionFactory().getConnection().serverCommands().setConfig("notify-keyspace-events", "Ex");
        BlockingQueue<RedisSeatHoldAdapter.SeatKey> expired = new LinkedBlockingQueue<>();
        var container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        container.addMessageListener((message, pattern) ->
                RedisSeatHoldAdapter.parseSeatKey(new String(message.getBody(), StandardCharsets.UTF_8))
                    .ifPresent(expired::add),
            new PatternTopic("__keyevent@*__:expired"));
        container.afterPropertiesSet();
        container.start();
        try {
            UUID seat = UUID.randomUUID();
            adapter.holdSeats(showtime, List.of(seat), UUID.randomUUID(), 1);

            assertThat(expired.poll(10, SECONDS)).isEqualTo(new RedisSeatHoldAdapter.SeatKey(showtime, seat));
        } finally {
            container.stop();
            container.destroy();
        }
    }

    private static <T> List<T> runConcurrently(List<Callable<T>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (Callable<T> task : tasks) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return task.call();
                }));
            }
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> f : futures) results.add(f.get(20, SECONDS));
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
