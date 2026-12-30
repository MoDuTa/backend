package com.moduta.rental.regional.domain.rental;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 끝내거나 정정하려고 잠근 대여(ERD 3.4).
 *
 * @param userId 탈퇴 확정으로 회원 번호를 지웠으면 null
 * @param feeItems 고정한 요금 항목. 선점할 때의 정책 버전을 알지 못했으면 null이고 요금 확정만 미룬다(D-RNT-141)
 * @param theftConvertedAt 도난 전환된 적이 있으면 그 시각
 * @param feeRevision 확정 차수. 요금 미확정이면 0
 */
public record Rental(
        String rentalId,
        @Nullable String userId,
        String bikeNo,
        RentalStatus status,
        OffsetDateTime startedAt,
        OffsetDateTime dueAt,
        String passId,
        String rentStationId,
        @Nullable FeeItems feeItems,
        @Nullable EndReason endReason,
        @Nullable OffsetDateTime endedAt,
        @Nullable String returnStationId,
        @Nullable OffsetDateTime theftConvertedAt,
        int feeRevision,
        boolean isNoCharge,
        boolean isTheftHold) {

    public boolean isEnded() {
        return status == RentalStatus.ENDED;
    }

    /** 요금 항목이 없으면 유예시간을 0분으로 본다(D-RNT-133). */
    public boolean isLateAt(OffsetDateTime time) {
        return feeItems == null ? time.isAfter(dueAt) : feeItems.isLateReturn(dueAt, time);
    }
}
