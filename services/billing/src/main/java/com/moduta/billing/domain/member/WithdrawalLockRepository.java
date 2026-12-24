package com.moduta.billing.domain.member;

import org.springframework.data.repository.Repository;

/** 탈퇴 잠금 */
public interface WithdrawalLockRepository extends Repository<WithdrawalLock, WithdrawalLockId> {

    boolean existsByUserIdAndStatus(String userId, WithdrawalLockStatus status);

    default boolean isWithdrawing(String userId) {
        return existsByUserIdAndStatus(userId, WithdrawalLockStatus.PROCESSING);
    }
}
