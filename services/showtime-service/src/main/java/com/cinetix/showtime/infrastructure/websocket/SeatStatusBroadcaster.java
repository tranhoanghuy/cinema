package com.cinetix.showtime.infrastructure.websocket;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Broadcasts seat status changes to WebSocket subscribers.
 * Topic: /topic/showtime/{showtimeId}/seats
 * Payload: { showtimeId, seatIds[], status, timestamp, expiresAt? (epoch ms, HELD only) }
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class SeatStatusBroadcaster {

    private final SimpMessagingTemplate messagingTemplate;

    public void broadcastSeatUpdate(UUID showtimeId, List<String> seatIds, String status) {
        broadcastSeatUpdate(showtimeId, seatIds, status, null);
    }

    public void broadcastSeatUpdate(UUID showtimeId, List<String> seatIds, String status, Instant expiresAt) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("showtimeId", showtimeId.toString());
        payload.put("seatIds", seatIds);
        payload.put("status", status);
        payload.put("timestamp", System.currentTimeMillis());
        if (expiresAt != null) {
            payload.put("expiresAt", expiresAt.toEpochMilli());
        }
        String destination = "/topic/showtime/" + showtimeId + "/seats";
        messagingTemplate.convertAndSend(destination, payload);
        log.debug("Broadcasted seat update: showtimeId={} seats={} status={} expiresAt={}",
            showtimeId, seatIds, status, expiresAt);
    }
}
