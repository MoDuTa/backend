package com.moduta.rental.regional.domain.rental;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 잠그고 읽은 끝난 대여.
 *
 * @param userId 탈퇴 확정으로 회원 번호를 지웠으면 null
 * @param isNoCharge 요금 없이 종료(F-RNT-07 A2)
 * @param isFeePending 요금 항목이 없어 첫 확정을 미뤘는지(D-RNT-141)
 */
public record EndedRental(
        String rentalId,
        @Nullable String userId,
        String passId,
        OffsetDateTime startedAt,
        OffsetDateTime dueAt,
        OffsetDateTime endedAt,
        String endReason,
        @Nullable String returnStationId,
        boolean isNoCharge,
        boolean isFeePending) {}
