package com.moduta.billing.application.withdrawal;

import com.moduta.billing.domain.member.MemberRepository;
import com.moduta.billing.domain.member.WithdrawalLockRepository;
import com.moduta.billing.domain.member.WithdrawalLockStatus;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.persistence.DatabaseTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-BIL-20 회원 탈퇴 취소와 확정(1단계). 취소된 탈퇴 요청의 잠금만 풀어 구매와 대여를 다시 할 수 있게 한다. */
@Service
@RequiredArgsConstructor
public class CancelWithdrawal {

    private final MemberRepository members;
    private final WithdrawalLockRepository locks;
    private final DatabaseTime databaseTime;

    /** 앞 요청의 늦은 취소는 지금 잠금을 풀지 않고, 이미 끝난 요청의 취소는 결과를 바꾸지 않는다. */
    @Transactional
    public void execute(String userId, String withdrawalRequestId) {
        LogContext.businessId(withdrawalRequestId);
        members.insertIfAbsent(userId);
        members.findByIdForUpdate(userId);
        OffsetDateTime now = databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
        if (locks.closeIfProcessing(userId, withdrawalRequestId, WithdrawalLockStatus.CANCELED, now) == 0) {
            locks.insertCanceledIfAbsent(userId, withdrawalRequestId, now);
        }
    }
}
