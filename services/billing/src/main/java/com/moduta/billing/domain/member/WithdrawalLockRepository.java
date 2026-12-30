package com.moduta.billing.domain.member;

import java.util.List;
import org.springframework.data.repository.Repository;

/** 탈퇴 잠금. 회원 행을 잡은 뒤에만 바꾼다(ERD 3.1). */
public interface WithdrawalLockRepository
        extends Repository<WithdrawalLock, WithdrawalLockId>, WithdrawalLockRepositoryCustom {

    /** 회원이 탈퇴를 신청한 횟수만큼이라 한 번에 읽는다. */
    List<WithdrawalLock> findByUserId(String userId);

    boolean existsByUserIdAndStatus(String userId, WithdrawalLockStatus status);

    default boolean isWithdrawing(String userId) {
        return existsByUserIdAndStatus(userId, WithdrawalLockStatus.PROCESSING);
    }
}
