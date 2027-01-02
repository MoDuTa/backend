package com.moduta.billing.domain.member;

import java.time.OffsetDateTime;
import java.util.List;

/** 잠금의 상태는 탈퇴 처리 중일 때만 바뀐다(ERD 3.2). */
public interface WithdrawalLockRepositoryCustom {

    /** 회원당 진행 중 잠금은 하나다(유일 제약). 앞 잠금을 먼저 끝낸다. */
    void insert(WithdrawalLock lock);

    /** 탈퇴 처리 중인 잠금을 끝낸다. 그 번호의 잠금이 없거나 이미 끝났으면 0 */
    int closeIfProcessing(
            String userId, String withdrawalRequestId, WithdrawalLockStatus closedStatus, OffsetDateTime closedAt);

    /** 잠금보다 먼저 온 취소를 남겨 늦게 온 잠금을 거절하게 한다. 그 번호의 기록이 이미 있으면 0 */
    int insertCanceledIfAbsent(String userId, String withdrawalRequestId, OffsetDateTime closedAt);

    /** 탈퇴를 시작할 수 없게 하는 청구 거래를 전국에서 센다. 없는 사유는 빠진다. */
    List<WithdrawalBlock> findBlocks(String userId);
}
