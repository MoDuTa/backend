package com.moduta.rental.regional.application.report;

import com.moduta.rental.regional.application.bike.BikeLocks;
import com.moduta.rental.regional.application.bike.InspectionRequests;
import com.moduta.rental.regional.application.bike.LockedBike;
import com.moduta.rental.regional.application.report.dto.ResolveUserReportCommand;
import com.moduta.rental.regional.application.ride.RideEnding;
import com.moduta.rental.regional.application.ride.TheftReturn;
import com.moduta.rental.regional.domain.bike.AdminNote;
import com.moduta.rental.regional.domain.bike.BikeUsage;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.bike.UsageCause;
import com.moduta.rental.regional.domain.rental.CorrectionCause;
import com.moduta.rental.regional.domain.rental.EndReason;
import com.moduta.rental.regional.domain.rental.Rental;
import com.moduta.rental.regional.domain.rental.RentalEndRecordRepository;
import com.moduta.rental.regional.domain.rental.RideEnd;
import java.time.OffsetDateTime;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 신고 처리 방식대로 대여를 끝내거나 정정하고 자전거를 옮긴다(F-RNT-07 A1~A3). 대여와 자전거를 잠그고 보정할 수 있는지 확인한 뒤에 부른다. */
@Component
@RequiredArgsConstructor
class ReportCorrection {

    private final RideEnding endings;
    private final TheftReturn theftReturns;
    private final RentalEndRecordRepository endRecords;
    private final BikeLocks bikes;
    private final BikeUsageRepository usages;
    private final InspectionRequests inspections;

    /** 이용 중이거나 연체인 대여를 끝낸다(S3). */
    void end(
            ResolveUserReportCommand command,
            Rental rental,
            LockedBike bike,
            OffsetDateTime endedAt,
            OffsetDateTime now) {
        BikeUsage usage = bike.usage();
        if (!rental.rentalId().equals(usage.rentalId())) {
            throw new IllegalStateException("대여와 자전거의 상태가 맞지 않습니다: " + rental.rentalId());
        }
        endings.end(rental, toEnd(command, rental, endedAt), now);
        switch (command.getResolution()) {
            case RETURN_FIX -> release(command, bike, stationIdOf(command), now);
            case NO_CHARGE_END -> release(command, bike, rental.rentStationId(), now);
            case END_AND_CHECK -> {
                usages.loseByUnlockFailure(usage, command.getDecisionId(), noteOf(command), now);
                inspections.request(rental.bikeNo(), "POST_RIDE_CHECK", null, now, now);
            }
            case NO_FIX -> throw notCorrection();
        }
    }

    private void release(ResolveUserReportCommand command, LockedBike bike, String stationId, OffsetDateTime now) {
        usages.finishRideByAdmin(bike.usage(), stationId, command.getDecisionId(), noteOf(command), now);
        if (bike.canBeRentedWhenIdle()) {
            bikes.addToStock(stationId, now);
        }
    }

    /**
     * 도난 전환으로 끝난 대여를 정정한다(S4). 종료 시각이 전환 시각보다 앞이 아니면 종료 사유와 요금은 그대로 두고 자전거만 옮긴다(D-RNT-84).
     *
     * @return 종료 값과 요금을 정정했는지
     */
    boolean correct(
            ResolveUserReportCommand command,
            Rental rental,
            LockedBike bike,
            OffsetDateTime endedAt,
            OffsetDateTime now) {
        boolean isBeforeConversion = endedAt.isBefore(Objects.requireNonNull(rental.theftConvertedAt()));
        if (isBeforeConversion) {
            endings.correct(rental, toEnd(command, rental, endedAt), causeOf(command), now);
        }
        switch (command.getResolution()) {
            case RETURN_FIX -> restore(command, rental, bike, stationIdOf(command), now);
            case NO_CHARGE_END -> {
                restore(command, rental, bike, rental.rentStationId(), now);
                endRecords.markUnusedFixedIfFirst(rental.rentalId(), now);
            }
            // 도난 전환할 때 미회수로 바꾸고 점검도 지정했다
            case END_AND_CHECK -> {}
            case NO_FIX -> throw notCorrection();
        }
        return isBeforeConversion;
    }

    private void restore(
            ResolveUserReportCommand command, Rental rental, LockedBike bike, String stationId, OffsetDateTime now) {
        theftReturns.restoreIfLost(
                rental, bike, stationId, UsageCause.ADMIN_FIX, command.getDecisionId(), noteOf(command), now);
    }

    private static RideEnd toEnd(ResolveUserReportCommand command, Rental rental, OffsetDateTime endedAt) {
        return switch (command.getResolution()) {
            case RETURN_FIX -> RideEnd.of(rental, EndReason.ADMIN_RETURN, endedAt, stationIdOf(command));
            case NO_CHARGE_END -> RideEnd.ofNoCharge(rental, endedAt);
            case END_AND_CHECK -> RideEnd.of(rental, EndReason.ADMIN_CLOSED, endedAt, null);
            case NO_FIX -> throw notCorrection();
        };
    }

    private static CorrectionCause causeOf(ResolveUserReportCommand command) {
        return switch (command.getResolution()) {
            case RETURN_FIX -> CorrectionCause.REPORT_RETURN;
            case NO_CHARGE_END -> CorrectionCause.REPORT_NO_CHARGE;
            case END_AND_CHECK -> CorrectionCause.REPORT_END;
            case NO_FIX -> throw notCorrection();
        };
    }

    private static AdminNote noteOf(ResolveUserReportCommand command) {
        return new AdminNote(command.getHandlerId(), null);
    }

    /** 반납 보정에는 대여소가 반드시 있다. API가 먼저 확인한다. */
    private static String stationIdOf(ResolveUserReportCommand command) {
        return Objects.requireNonNull(command.getReturnStationId());
    }

    private static IllegalStateException notCorrection() {
        return new IllegalStateException("보정 없이 종료는 대여를 바꾸지 않습니다");
    }
}
