package com.cinetix.showtime.infrastructure.grpc;

import com.cinetix.common.exception.BusinessException;
import com.cinetix.grpc.common.v1.Error;
import com.cinetix.grpc.showtime.v1.*;
import com.cinetix.showtime.application.SeatReservationService;
import com.cinetix.showtime.application.SeatReservationService.HoldOutcome;
import com.cinetix.showtime.domain.model.SeatStatusEntry;
import com.cinetix.showtime.domain.model.Showtime;
import com.cinetix.showtime.infrastructure.persistence.ShowtimeJpaRepository;
import com.cinetix.showtime.domain.model.valueobject.ShowtimeId;
import com.google.protobuf.Timestamp;
import io.grpc.stub.StreamObserver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.devh.boot.grpc.server.service.GrpcService;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@GrpcService
@RequiredArgsConstructor
@Slf4j
public class ShowtimeGrpcServiceImpl extends ShowtimeServiceGrpc.ShowtimeServiceImplBase {

    private final ShowtimeJpaRepository  showtimeRepo;
    private final SeatReservationService reservations;

    @Override
    public void getShowtime(GetShowtimeRequest request, StreamObserver<GetShowtimeResponse> observer) {
        try {
            ShowtimeId id = ShowtimeId.of(request.getShowtimeId());
            Showtime showtime = showtimeRepo.findById(id).orElse(null);
            if (showtime == null) {
                observer.onNext(GetShowtimeResponse.newBuilder()
                    .setError(Error.newBuilder().setCode("NOT_FOUND")
                        .setMessage("Showtime not found: " + id).build())
                    .build());
                observer.onCompleted();
                return;
            }

            ShowtimeDetail detail = ShowtimeDetail.newBuilder()
                .setShowtimeId(showtime.getId().toString())
                .setMovieId(showtime.getMovieId().toString())
                .setMovieTitle(showtime.getMovieTitle())
                .setCinemaId(showtime.getCinemaId().toString())
                .setCinemaName(showtime.getCinemaName())
                .setScreenId(showtime.getScreenId().toString())
                .setScreenName(showtime.getScreenName())
                .setFormat(showtime.getFormat())
                .setAudioType(showtime.getAudioType())
                .setStartTime(toProtoTimestamp(showtime.getStartTime()))
                .setEndTime(toProtoTimestamp(showtime.getEndTime()))
                .setStatus(showtime.getStatus().name())
                .setTotalSeats(showtime.getTotalSeats())
                .setAvailableSeats(showtime.getAvailableSeats())
                .setBasePrice(com.cinetix.grpc.common.v1.Money.newBuilder()
                    .setAmountMinorUnits(showtime.getBasePrice()).setCurrency(showtime.getCurrency()).build())
                .setVipPrice(com.cinetix.grpc.common.v1.Money.newBuilder()
                    .setAmountMinorUnits(showtime.getVipPrice()).setCurrency(showtime.getCurrency()).build())
                .setCouplePrice(com.cinetix.grpc.common.v1.Money.newBuilder()
                    .setAmountMinorUnits(showtime.getCouplePrice()).setCurrency(showtime.getCurrency()).build())
                .build();

            observer.onNext(GetShowtimeResponse.newBuilder().setShowtime(detail).build());
            observer.onCompleted();
        } catch (Exception e) {
            log.error("getShowtime error: {}", e.getMessage(), e);
            observer.onError(io.grpc.Status.INTERNAL.withDescription(e.getMessage()).asRuntimeException());
        }
    }

    // Seat operations delegate to SeatReservationService, whose transactions have already committed
    // (or rolled back) by the time a response is written here.

    @Override
    public void holdSeats(HoldSeatsRequest request, StreamObserver<HoldSeatsResponse> observer) {
        try {
            int ttl = request.getTtlSeconds() > 0 ? request.getTtlSeconds() : 600;
            HoldOutcome outcome = reservations.hold(UUID.fromString(request.getShowtimeId()),
                toUuids(request.getSeatIdsList()), UUID.fromString(request.getBookingId()), ttl);

            HoldSeatsResponse response = switch (outcome) {
                case HoldOutcome.Held held -> HoldSeatsResponse.newBuilder()
                    .setSuccess(HoldSeatsSuccess.newBuilder()
                        .setExpiresAt(toProtoTimestamp(held.expiresAt()))
                        .addAllHeldSeats(held.seats().stream().map(this::toHoldDetail).toList())
                        .setRemainingSeats(held.remainingSeats())
                        .build())
                    .build();
                case HoldOutcome.Rejected rejected -> HoldSeatsResponse.newBuilder()
                    .setFailure(HoldSeatsFailure.newBuilder()
                        .setError(Error.newBuilder().setCode(rejected.code()).setMessage(rejected.message()).build())
                        .addAllUnavailableSeats(rejected.unavailableSeats())
                        .build())
                    .build();
            };
            observer.onNext(response);
            observer.onCompleted();
        } catch (Exception e) {
            log.error("holdSeats error: {}", e.getMessage(), e);
            observer.onError(io.grpc.Status.INTERNAL.withDescription(e.getMessage()).asRuntimeException());
        }
    }

    @Override
    public void releaseSeats(ReleaseSeatsRequest request, StreamObserver<ReleaseSeatsResponse> observer) {
        try {
            List<UUID> released = reservations.release(UUID.fromString(request.getShowtimeId()),
                toUuids(request.getSeatIdsList()), UUID.fromString(request.getBookingId()));
            observer.onNext(ReleaseSeatsResponse.newBuilder()
                .setSuccess(true)
                .setReleasedCount(released.size())
                .build());
            observer.onCompleted();
        } catch (Exception e) {
            log.error("releaseSeats error: {}", e.getMessage(), e);
            observer.onNext(ReleaseSeatsResponse.newBuilder()
                .setSuccess(false)
                .setError(Error.newBuilder().setCode("RELEASE_FAILED").setMessage(e.getMessage()).build())
                .build());
            observer.onCompleted();
        }
    }

    @Override
    public void confirmSeats(ConfirmSeatsRequest request, StreamObserver<ConfirmSeatsResponse> observer) {
        List<String> seatIds = request.getSeatIdsList();
        try {
            Instant confirmedAt = reservations.confirm(UUID.fromString(request.getShowtimeId()),
                toUuids(seatIds), UUID.fromString(request.getBookingId()));
            observer.onNext(ConfirmSeatsResponse.newBuilder()
                .setSuccess(ConfirmSeatsSuccess.newBuilder()
                    .setConfirmedAt(toProtoTimestamp(confirmedAt))
                    .addAllConfirmedSeatIds(seatIds)
                    .build())
                .build());
        } catch (BusinessException e) {
            log.warn("confirmSeats rejected: bookingId={} {}: {}", request.getBookingId(), e.getErrorCode(), e.getMessage());
            observer.onNext(confirmError(e.getErrorCode(), e.getMessage()));
        } catch (Exception e) {
            log.error("confirmSeats error: {}", e.getMessage(), e);
            observer.onNext(confirmError("CONFIRM_FAILED", e.getMessage()));
        }
        observer.onCompleted();
    }

    @Override
    public void forceReleaseByBooking(ForceReleaseByBookingRequest request,
                                       StreamObserver<ReleaseSeatsResponse> observer) {
        try {
            List<UUID> released = reservations.forceRelease(UUID.fromString(request.getBookingId()),
                UUID.fromString(request.getShowtimeId()));
            observer.onNext(ReleaseSeatsResponse.newBuilder()
                .setSuccess(true)
                .setReleasedCount(released.size())
                .build());
            observer.onCompleted();
        } catch (Exception e) {
            log.error("forceReleaseByBooking error: {}", e.getMessage(), e);
            observer.onNext(ReleaseSeatsResponse.newBuilder()
                .setSuccess(false)
                .setError(Error.newBuilder().setCode("FORCE_RELEASE_FAILED").setMessage(e.getMessage()).build())
                .build());
            observer.onCompleted();
        }
    }

    private SeatHoldDetail toHoldDetail(SeatStatusEntry seat) {
        return SeatHoldDetail.newBuilder()
            .setSeatId(seat.getSeatId().toString())
            .setSeatCode(seat.getSeatCode())
            .setCategory(seat.getCategory().name())
            .setPrice(com.cinetix.grpc.common.v1.Money.newBuilder()
                .setAmountMinorUnits(seat.getUnitPrice())
                .setCurrency("VND").build())
            .build();
    }

    private static ConfirmSeatsResponse confirmError(String code, String message) {
        return ConfirmSeatsResponse.newBuilder()
            .setError(Error.newBuilder().setCode(code).setMessage(message == null ? "" : message).build())
            .build();
    }

    private static List<UUID> toUuids(List<String> ids) {
        return ids.stream().map(UUID::fromString).toList();
    }

    private Timestamp toProtoTimestamp(Instant instant) {
        return Timestamp.newBuilder()
            .setSeconds(instant.getEpochSecond())
            .setNanos(instant.getNano())
            .build();
    }
}
