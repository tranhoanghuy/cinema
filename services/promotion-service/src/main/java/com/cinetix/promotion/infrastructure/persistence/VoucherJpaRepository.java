package com.cinetix.promotion.infrastructure.persistence;

import com.cinetix.promotion.domain.model.Voucher;
import com.cinetix.promotion.domain.model.VoucherStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface VoucherJpaRepository extends JpaRepository<Voucher, UUID> {
    Optional<Voucher> findByCode(String code);
    Optional<Voucher> findByCodeAndStatus(String code, VoucherStatus status);
    Optional<Voucher> findByBookingId(UUID bookingId);

    /**
     * Guarded update: redeems only if the voucher is still ACTIVE. Atomic at the database level,
     * so of N concurrent callers exactly one gets 1 row; the others get 0.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
        UPDATE Voucher v
           SET v.status = com.cinetix.promotion.domain.model.VoucherStatus.REDEEMED,
               v.bookingId = :bookingId, v.redemptionId = :redemptionId, v.redeemedAt = :at
         WHERE v.id = :id
           AND v.status = com.cinetix.promotion.domain.model.VoucherStatus.ACTIVE""")
    int redeemIfActive(@Param("id") UUID id, @Param("bookingId") UUID bookingId,
                       @Param("redemptionId") UUID redemptionId, @Param("at") Instant at);

    /** Guarded update: releases the voucher only if it is still REDEEMED by this booking. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
        UPDATE Voucher v
           SET v.status = com.cinetix.promotion.domain.model.VoucherStatus.ACTIVE,
               v.bookingId = null, v.redemptionId = null, v.redeemedAt = null
         WHERE v.id = :id
           AND v.bookingId = :bookingId
           AND v.status = com.cinetix.promotion.domain.model.VoucherStatus.REDEEMED""")
    int releaseIfRedeemedBy(@Param("id") UUID id, @Param("bookingId") UUID bookingId);
}
