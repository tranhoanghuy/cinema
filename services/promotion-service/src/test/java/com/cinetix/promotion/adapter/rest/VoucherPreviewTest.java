package com.cinetix.promotion.adapter.rest;

import com.cinetix.common.exception.BusinessException;
import com.cinetix.promotion.application.PromotionApplicationService;
import com.cinetix.promotion.application.PromotionApplicationService.ValidationResult;
import com.cinetix.promotion.domain.model.DiscountType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** F-01/F-02: the checkout page needs a real answer for "is this code valid, and for how much". */
class VoucherPreviewTest {

    private final PromotionApplicationService service = mock(PromotionApplicationService.class);
    private final PromotionController controller = new PromotionController(service);
    private final UUID customer = UUID.randomUUID();

    @BeforeEach
    void signIn() {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(customer.toString()).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void validCode_returnsDiscount_forTheCallingCustomer() {
        UUID cinema = UUID.randomUUID(), movie = UUID.randomUUID();
        when(service.validateVoucher("SUMMER50", customer, 200_000, cinema, movie)).thenReturn(new ValidationResult(
            UUID.randomUUID(), UUID.randomUUID(), "Summer", DiscountType.PERCENT, 50, 100_000, 100_000, Instant.now()));

        var body = controller.validate(new PromotionController.ValidateVoucherRequest("SUMMER50", 200_000, cinema, movie))
            .getBody().getData();

        assertThat(body.valid()).isTrue();
        assertThat(body.discount()).isEqualTo(100_000);
    }

    @Test
    void unknownCode_isInvalid_withReason() {
        when(service.validateVoucher(eq("NOPE"), eq(customer), anyLong(), any(), any()))
            .thenThrow(new BusinessException("VOUCHER_NOT_FOUND", "Voucher not found: NOPE"));

        var body = controller.validate(new PromotionController.ValidateVoucherRequest("NOPE", 200_000, null, null))
            .getBody().getData();

        assertThat(body.valid()).isFalse();
        assertThat(body.discount()).isZero();
        assertThat(body.message()).isEqualTo("Mã giảm giá không tồn tại");
    }

    @Test
    void unusableCode_isInvalid() {
        when(service.validateVoucher(any(), any(), anyLong(), any(), any()))
            .thenThrow(new BusinessException("VOUCHER_NOT_USABLE", "Voucher is not usable: status=REDEEMED"));

        var body = controller.validate(new PromotionController.ValidateVoucherRequest("USED", 200_000, null, null))
            .getBody().getData();

        assertThat(body.valid()).isFalse();
        assertThat(body.message()).isEqualTo("Mã giảm giá đã được dùng hoặc không dành cho bạn");
    }
}
