package com.moduta.rental.regional.domain.rental;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 확정하거나 정정한 요금 한 차수(ERD 3.5).
 *
 * @param userId 탈퇴 확정으로 회원 번호를 지운 대여면 null
 * @param returnStationId 반납으로 끝나지 않았으면 null
 * @param correctionCause 첫 확정이면 null
 */
public record FeeConfirmation(
        String rentalId,
        @Nullable String userId,
        String passId,
        int revision,
        int amount,
        String endReason,
        OffsetDateTime startedAt,
        OffsetDateTime endedAt,
        @Nullable String returnStationId,
        boolean isNoCharge,
        @Nullable String correctionCause,
        String policyVersion,
        OffsetDateTime confirmedAt) {}
