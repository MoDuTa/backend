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
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-BIL-20 회원 탈퇴 취소와 확정(2단계, E1). 진행 중인 잠금과 번호가 같은 확정만 반영해 남은 이용권을 소멸시키고 그 회원의 충돌 건을 닫는다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class ConfirmWithdrawal {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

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
        OffsetDateTime confirmedAt = toStored(command.getConfirmedAt());
        if (locks.closeIfProcessing(userId, requestId, WithdrawalLockStatus.CONFIRMED, confirmedAt) == 1) {
            passes.voidUnexpired(userId, confirmedAt);
            successions.voidWaiting(userId, confirmedAt);
            successions.rejectWithdrawing(userId, confirmedAt);
            opsCases.closeWithdrawalConflicts(userId, now());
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
            recordConflict(command, status, recorded);
        }
    }

    /** E1. ROOT가 account에서 확정된 번호를 골라 충돌 건을 등록하도록 확정으로 온 번호와 잠긴 번호를 함께 싣는다. */
    private void recordConflict(
            ConfirmWithdrawalCommand command, @Nullable WithdrawalLockStatus status, List<WithdrawalLock> recorded) {
        String requestId = command.getWithdrawalRequestId();
        @Nullable
        String lockedRequestId = recorded.stream()
                .filter(WithdrawalLock::isProcessing)
                .map(WithdrawalLock::getWithdrawalRequestId)
                .findFirst()
                .orElse(null);
        OffsetDateTime now = now();
        OpsCase conflict = new OpsCase(
                numbers.next(),
                OpsCaseType.WITHDRAWAL_CONFLICT,
                OpsCaseTarget.WITHDRAWAL,
                requestId,
                null,
                command.getUserId(),
                lockedRequest(lockedRequestId),
                now);
        if (recorded.stream().anyMatch(lock -> lock.getStatus() == WithdrawalLockStatus.CONFIRMED)) {
            // 이용권은 이미 소멸했고 이 건을 닫을 확정도 더 오지 않는다. ROOT가 할 일이 없어 기록만 남긴다
            if (opsCases.insertClosedIfAbsent(conflict) == 1) {
                log.warn("이미 탈퇴가 확정된 회원에게 다른 탈퇴 확정이 왔습니다. 탈퇴 요청 {}, 그 요청의 기록 {}", requestId, status);
            }
            return;
        }
        if (opsCases.insertIfAbsent(conflict) == 1) {
            log.error(
                    "진행 중인 잠금과 맞지 않는 탈퇴 확정이라 이용권을 소멸시키지 않았습니다. 탈퇴 요청 {}, 그 요청의 기록 {}, 진행 중인 잠금 {}",
                    requestId,
                    status,
                    lockedRequestId);
            alert(conflict.caseId(), requestId, lockedRequestId, now);
            return;
        }
        alertAgainIfReplayed(requestId, status, lockedRequestId, toStored(command.getOccurredAt()), now);
    }

    /**
     * account는 담당자가 확정을 다시 보낼 때 자기 충돌 건을 닫는다. 그 확정도 맞지 않으면 아무도 모르게 되므로 다시 알린다(D-BIL-40).
     *
     * <p>자동 재전송은 처음 확정의 발생 시각을 그대로 담아 와서 건을 연 때보다 늦지 않다.
     */
    private void alertAgainIfReplayed(
            String requestId,
            @Nullable WithdrawalLockStatus status,
            @Nullable String lockedRequestId,
            OffsetDateTime replayedAt,
            OffsetDateTime now) {
        opsCases.markWithdrawalConflictReplayed(requestId, lockedRequestId, replayedAt)
                .ifPresent(caseId -> {
                    log.error(
                            "다시 보낸 탈퇴 확정도 진행 중인 잠금과 맞지 않습니다. 탈퇴 요청 {}, 그 요청의 기록 {}, 진행 중인 잠금 {}",
                            requestId,
                            status,
                            lockedRequestId);
                    // 받는 쪽은 같은 원인 번호의 경보를 한 번만 보낸다
                    String causeId = caseId + ":"
                            + DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(replayedAt.atZoneSameInstant(KOREA));
                    alert(causeId, requestId, lockedRequestId, now);
                });
    }

    private void alert(String causeId, String requestId, @Nullable String lockedRequestId, OffsetDateTime now) {
        alerts.requestOpsAlert(new OpsAlert(
                OpsAlertType.BIL_WITHDRAWAL_CONFLICT, null, causeId, requestId, now, lockedRequest(lockedRequestId)));
    }

    private static Map<String, @Nullable String> lockedRequest(@Nullable String lockedRequestId) {
        return Collections.singletonMap("lockedWithdrawalRequestId", lockedRequestId);
    }

    private OffsetDateTime now() {
        return databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }

    private static OffsetDateTime toStored(OffsetDateTime time) {
        return time.withOffsetSameInstant(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
    }
}
