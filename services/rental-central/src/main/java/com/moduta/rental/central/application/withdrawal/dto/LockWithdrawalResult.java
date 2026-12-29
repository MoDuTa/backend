package com.moduta.rental.central.application.withdrawal.dto;

import com.moduta.rental.central.domain.withdrawal.LockRejectCode;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 탈퇴 잠금의 결과. 둘 가운데 하나만 있다.
 *
 * @param rejectCode 거절한 이유. 잠갔으면 없다
 * @param lockedAt 처음 잠근 시각. 거절했으면 없다
 */
public record LockWithdrawalResult(
        @Nullable LockRejectCode rejectCode, @Nullable OffsetDateTime lockedAt) {

    public static LockWithdrawalResult locked(OffsetDateTime lockedAt) {
        return new LockWithdrawalResult(null, lockedAt);
    }

    public static LockWithdrawalResult rejected(LockRejectCode rejectCode) {
        return new LockWithdrawalResult(rejectCode, null);
    }
}
