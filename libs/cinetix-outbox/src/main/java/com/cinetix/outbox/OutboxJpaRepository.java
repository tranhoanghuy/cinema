package com.cinetix.outbox;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface OutboxJpaRepository extends JpaRepository<OutboxEvent, UUID> {

    long countByStatus(OutboxStatus status);

    /**
     * Claims a batch of due events. Rows stay locked until the caller's transaction ends;
     * concurrent relays skip them instead of publishing the same events twice.
     */
    @Query(value = """
        SELECT * FROM outbox_events
        WHERE status = 'PENDING'
          AND (retry_after IS NULL OR retry_after <= NOW())
        ORDER BY created_at
        LIMIT :limit
        FOR UPDATE SKIP LOCKED
        """, nativeQuery = true)
    List<OutboxEvent> findPendingBatch(@Param("limit") int limit);

    @Modifying
    @Query("""
        UPDATE OutboxEvent o
        SET o.status = com.cinetix.outbox.OutboxStatus.PROCESSED, o.processedAt = :at
        WHERE o.id = :id
        """)
    void markProcessed(@Param("id") UUID id, @Param("at") Instant at);

    @Modifying
    @Query("""
        UPDATE OutboxEvent o
        SET o.retryCount = o.retryCount + 1, o.errorMessage = :error, o.retryAfter = :retryAfter
        WHERE o.id = :id
        """)
    void scheduleRetry(@Param("id") UUID id, @Param("error") String error, @Param("retryAfter") Instant retryAfter);

    @Modifying
    @Query("""
        UPDATE OutboxEvent o
        SET o.status = com.cinetix.outbox.OutboxStatus.FAILED, o.errorMessage = :error
        WHERE o.id = :id
        """)
    void markFailed(@Param("id") UUID id, @Param("error") String error);
}
