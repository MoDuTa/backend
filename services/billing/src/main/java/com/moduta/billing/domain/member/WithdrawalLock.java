package com.moduta.billing.domain.member;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** 탈퇴 요청 하나의 잠금(ERD 3.2). */
@Getter
@Entity
@IdClass(WithdrawalLockId.class)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class WithdrawalLock {

    @Id
    private String userId;

    @Id
    private String withdrawalRequestId;

    @Enumerated(EnumType.STRING)
    private WithdrawalLockStatus status;

    /** account가 탈퇴를 접수한 시각. 취소가 잠금보다 먼저 온 기록에는 없다. */
    private @Nullable OffsetDateTime acceptedAt;

    /** 잠글 때 답한 남은 이용권 수. 잠근 적이 없으면 없다. */
    private @Nullable Integer remainingPassCount;

    public static WithdrawalLock create(
            String userId, String withdrawalRequestId, Instant acceptedAt, int remainingPassCount) {
        WithdrawalLock lock = new WithdrawalLock();
        lock.userId = userId;
        lock.withdrawalRequestId = withdrawalRequestId;
        lock.status = WithdrawalLockStatus.PROCESSING;
        lock.acceptedAt = acceptedAt.atOffset(ZoneOffset.UTC);
        lock.remainingPassCount = remainingPassCount;
        return lock;
    }

    public boolean isProcessing() {
        return status == WithdrawalLockStatus.PROCESSING;
    }

    /** 같은 요청 번호로 다시 온 접수 시각이 처음과 다른지. 접수 시각이 없는 기록은 비교하지 않는다. */
    public boolean hasOtherAcceptedAt(Instant other) {
        return acceptedAt != null && !acceptedAt.toInstant().equals(other);
    }

    /** 이 기록이 있으면 그 시각에 접수한 다른 요청은 이미 끝난 것이라 새로 잠그지 않는다(D-BIL-63). */
    public boolean preventsRequestAcceptedAt(Instant other) {
        return status == WithdrawalLockStatus.CONFIRMED
                || (acceptedAt != null && !acceptedAt.toInstant().isBefore(other));
    }
}
