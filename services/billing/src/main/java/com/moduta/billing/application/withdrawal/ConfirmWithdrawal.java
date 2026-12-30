package com.moduta.billing.application.withdrawal;

import com.moduta.billing.application.port.AlertPort;
import com.moduta.billing.application.port.AlertPort.OpsAlert;
import com.moduta.billing.application.port.AlertPort.OpsAlertType;
import com.moduta.billing.application.withdrawal.dto.ConfirmWithdrawalCommand;
import com.moduta.billing.domain.member.MemberRepository;
import com.moduta.billing.domain.member.WithdrawalLock;
import com.moduta.billing.domain.member.WithdrawalLockRepository;
import com.moduta.billing.domain.member.WithdrawalLockStatus;
import com.moduta.billing.domain.opscase.OpsCase;
import com.moduta.billing.domain.opscase.OpsCaseRepository;
import com.moduta.billing.domain.opscase.OpsCaseTarget;
import com.moduta.billing.domain.opscase.OpsCaseType;
import com.moduta.billing.domain.pass.PassRepository;
import com.moduta.billing.domain.succession.SuccessionRequestRepository;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-BIL-20 회원 탈퇴 취소와 확정(2단계, E1). 진행 중인 잠금과 번호가 같은 확정만 반영해 남은 이용권을 소멸시킨다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class ConfirmWithdrawal {

    private final MemberRepository members;
    private final WithdrawalLockRepository locks;
    private final PassRepository passes;
    private final SuccessionRequestRepository successions;
    private final OpsCaseRepository opsCases;
    private final AlertPort alerts;
    private final BusinessNumbers numbers;
    private final DatabaseTime databaseTime;

    /** 맞지 않는 확정도 확인할 건을 남기고 정상으로 끝낸다. 다시 시도해도 같고, account가 맞는 확정을 다시 보내야 풀리기 때문이다(D-BIL-40). */
    @Transactional
    public void execute(ConfirmWithdrawalCommand command) {
        String userId = command.getUserId();
        String requestId = command.getWithdrawalRequestId();
        LogContext.businessId(requestId);
        members.insertIfAbsent(userId);
        members.findByIdForUpdate(userId);
        OffsetDateTime confirmedAt =
                command.getConfirmedAt().withOffsetSameInstant(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        if (locks.closeIfProcessing(userId, requestId, WithdrawalLockStatus.CONFIRMED, confirmedAt) == 1) {
            passes.voidUnexpired(userId, confirmedAt);
            successions.voidWaiting(userId, confirmedAt);
            successions.rejectWithdrawing(userId, confirmedAt);
            return;
        }
        List<WithdrawalLock> recorded = locks.findByUserId(userId);
        @Nullable
        WithdrawalLockStatus status = recorded.stream()
                .filter(lock -> lock.getWithdrawalRequestId().equals(requestId))
                .map(WithdrawalLock::getStatus)
                .findFirst()
                .orElse(null);
        if (status != WithdrawalLockStatus.CONFIRMED) {
            openConflict(command, status, recorded);
        }
    }

    /** E1. ROOT가 account에서 확정된 번호를 골라 충돌 건을 등록하도록 확정으로 온 번호와 잠긴 번호를 함께 싣는다. */
    private void openConflict(
            ConfirmWithdrawalCommand command, @Nullable WithdrawalLockStatus status, List<WithdrawalLock> recorded) {
        String requestId = command.getWithdrawalRequestId();
        @Nullable
        String lockedRequestId = recorded.stream()
                .filter(WithdrawalLock::isProcessing)
                .map(WithdrawalLock::getWithdrawalRequestId)
                .findFirst()
                .orElse(null);
        Map<String, @Nullable String> locked = Collections.singletonMap("lockedWithdrawalRequestId", lockedRequestId);
        OffsetDateTime now = databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
        String caseId = numbers.next();
        int inserted = opsCases.insertIfAbsent(new OpsCase(
                caseId,
                OpsCaseType.WITHDRAWAL_CONFLICT,
                OpsCaseTarget.WITHDRAWAL,
                requestId,
                null,
                command.getUserId(),
                locked,
                now));
        if (inserted == 0) {
            return;
        }
        log.error(
                "진행 중인 잠금과 맞지 않는 탈퇴 확정이라 이용권을 소멸시키지 않았습니다. 탈퇴 요청 {}, 그 요청의 기록 {}, 진행 중인 잠금 {}",
                requestId,
                status,
                lockedRequestId);
        alerts.requestOpsAlert(
                new OpsAlert(OpsAlertType.BIL_WITHDRAWAL_CONFLICT, null, caseId, requestId, now, locked));
    }
}
