package com.cinetix.promotion.adapter.rest;

import com.cinetix.common.exception.BusinessException;
import com.cinetix.common.web.ApiResponse;
import com.cinetix.security.CurrentUser;
import com.cinetix.promotion.application.PromotionApplicationService;
import com.cinetix.promotion.domain.model.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/promotions")
@RequiredArgsConstructor
public class PromotionController {

    private final PromotionApplicationService appService;

    @GetMapping
    public ResponseEntity<ApiResponse<List<Promotion>>> listActive(
        @RequestParam(required = false) UUID cinemaId,
        @RequestParam(required = false) UUID movieId) {
        return ResponseEntity.ok(ApiResponse.success(appService.listActivePromotions(cinemaId, movieId)));
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<Promotion>> create(@RequestBody Promotion promotion) {
        return ResponseEntity.status(201).body(ApiResponse.success(appService.createPromotion(promotion)));
    }

    /**
     * Checkout preview: is this code usable by the caller, and how much would it take off. Business
     * rejections come back as valid=false with a reason, not as an error. The booking saga validates
     * again against the server-side price, so the client-sent amount only affects this preview.
     */
    @PostMapping("/validate")
    public ResponseEntity<ApiResponse<VoucherPreview>> validate(@RequestBody ValidateVoucherRequest req) {
        if (req.code() == null || req.code().isBlank())
            return ResponseEntity.ok(ApiResponse.success(VoucherPreview.invalid("Vui lòng nhập mã giảm giá")));
        try {
            var result = appService.validateVoucher(req.code().trim(), CurrentUser.id(), req.amount(),
                req.cinemaId(), req.movieId());
            return ResponseEntity.ok(ApiResponse.success(new VoucherPreview(true, result.discountAmount(), null)));
        } catch (BusinessException e) {
            return ResponseEntity.ok(ApiResponse.success(VoucherPreview.invalid(reason(e.getErrorCode()))));
        }
    }

    private static String reason(String code) {
        return switch (code) {
            case "VOUCHER_NOT_FOUND"  -> "Mã giảm giá không tồn tại";
            case "VOUCHER_NOT_USABLE" -> "Mã giảm giá đã được dùng hoặc không dành cho bạn";
            case "PROMOTION_EXPIRED"  -> "Chương trình khuyến mãi đã kết thúc";
            default                   -> "Mã giảm giá không hợp lệ";
        };
    }

    public record ValidateVoucherRequest(String code, long amount, UUID cinemaId, UUID movieId) {}

    public record VoucherPreview(boolean valid, long discount, String message) {
        static VoucherPreview invalid(String message) { return new VoucherPreview(false, 0, message); }
    }

    @PostMapping("/vouchers")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<Voucher>> createVoucher(@RequestBody CreateVoucherRequest req) {
        return ResponseEntity.status(201).body(ApiResponse.success(
            appService.createVoucher(req.code(), req.promotionId(), req.assignedCustomerId(), req.expiresAt())
        ));
    }

    public record CreateVoucherRequest(String code, UUID promotionId,
                                        UUID assignedCustomerId, Instant expiresAt) {}
}
