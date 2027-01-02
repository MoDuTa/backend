package com.moduta.rental.regional.application.report.dto;

import com.moduta.rental.regional.domain.rental.EndReason;
import com.moduta.rental.regional.domain.rental.FeeConfirmation;
import com.moduta.rental.regional.domain.rental.Rental;
import com.moduta.rental.regional.domain.rental.RentalStatus;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** 신고를 반영하거나 처리한 뒤의 대여와 요금. 거절했으면 지금 상태다. */
public final class RentalChange {

    private RentalChange() {}

    /** @param returnStationId 반납으로 끝나지 않았으면 null */
    public record RentalState(
            String rentalId,
            RentalStatus status,
            @Nullable EndReason endReason,
            @Nullable OffsetDateTime endedAt,
            @Nullable String returnStationId) {

        public static RentalState of(Rental rental) {
            return new RentalState(
                    rental.rentalId(), rental.status(), rental.endReason(), rental.endedAt(), rental.returnStationId());
        }
    }

    /**
     * 가장 큰 차수의 요금.
     *
     * @param correctionCause 첫 확정이면 null
     * @param isFeeChanged 이번에 새로 확정하거나 정정했는지
     */
    public record FeeState(
            int feeRevision, int feeAmount, @Nullable String correctionCause, boolean isFeeChanged) {

        public static FeeState of(FeeConfirmation fee, boolean isFeeChanged) {
            return new FeeState(fee.revision(), fee.amount(), fee.correctionCause(), isFeeChanged);
        }
    }
}
