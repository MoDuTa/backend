package com.moduta.billing.domain.member;

import java.util.Collection;
import java.util.List;
import org.springframework.data.repository.Repository;

/** 탈퇴 잠금. 회원 행을 잡은 뒤에만 바꾼다(ERD 3.1). */
public interface WithdrawalLockRepository
        extends Repository<WithdrawalLock, WithdrawalLockId>, WithdrawalLockRepositoryCustom {

    /** 회원이 탈퇴를 신청한 횟수만큼이라 한 번에 읽는다. */
    List<WithdrawalLock> findByUserId(String userId);

    boolean existsByUserIdAndStatusIn(String userId, Collection<WithdrawalLockStatus> statuses);

    /** 새 구매와 대여를 막을 회원인지. 확정 전에 Gateway를 지난 요청이 늦게 올 수 있어 탈퇴가 확정된 뒤에도 막는다(R-BIL-05). */
    default boolean isWithdrawingOrWithdrawn(String userId) {
        return existsByUserIdAndStatusIn(
                userId, List.of(WithdrawalLockStatus.PROCESSING, WithdrawalLockStatus.CONFIRMED));
    }
}
