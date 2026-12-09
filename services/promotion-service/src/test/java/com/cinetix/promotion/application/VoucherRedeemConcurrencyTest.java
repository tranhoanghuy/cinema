package com.cinetix.promotion.application;

import com.cinetix.common.exception.BusinessException;
import com.cinetix.promotion.domain.model.DiscountType;
import com.cinetix.promotion.domain.model.Promotion;
import com.cinetix.promotion.domain.model.Voucher;
import com.cinetix.promotion.infrastructure.persistence.PromotionJpaRepository;
import com.cinetix.promotion.infrastructure.persistence.VoucherJpaRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * B-23 proof on real PostgreSQL: N concurrent redeems of one single-use voucher -> exactly one wins,
 * and the promotion counts exactly one use. Skipped when Docker is unavailable.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers(disabledWithoutDocker = true)
@Import(PromotionApplicationService.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED) // each thread needs its own real transaction
class VoucherRedeemConcurrencyTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired PromotionApplicationService service;
    @Autowired VoucherJpaRepository vouchers;
    @Autowired PromotionJpaRepository promotions;

    @Test
    void concurrentRedeemsOfSameVoucher_exactlyOneWins() throws Exception {
        Instant now = Instant.now();
        Promotion promotion = promotions.save(Promotion.builder()
            .name("Race").discountType(DiscountType.FIXED).discountAmount(10_000)
            .startsAt(now.minus(1, ChronoUnit.DAYS)).endsAt(now.plus(1, ChronoUnit.DAYS)).build());
        Voucher voucher = vouchers.save(Voucher.builder()
            .code("RACE-" + UUID.randomUUID().toString().substring(0, 8)).promotionId(promotion.getId())
            .expiresAt(now.plus(1, ChronoUnit.DAYS)).build());

        int threads = 16;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            results.add(pool.submit(() -> {
                UUID bookingId = UUID.randomUUID();
                start.await();
                try {
                    service.redeemVoucher(voucher.getCode(), voucher.getId(), UUID.randomUUID(),
                        bookingId, 10_000, bookingId + "-redeem");
                    return true;
                } catch (BusinessException e) {
                    return false;
                }
            }));
        }
        start.countDown();
        int winners = 0;
        for (Future<Boolean> r : results) if (r.get(30, TimeUnit.SECONDS)) winners++;
        pool.shutdown();

        assertThat(winners).isEqualTo(1);
        assertThat(promotions.findById(promotion.getId()).orElseThrow().getCurrentUses()).isEqualTo(1);
    }
}
