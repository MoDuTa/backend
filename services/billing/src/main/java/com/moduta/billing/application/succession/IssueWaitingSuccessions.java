package com.moduta.billing.application.succession;

import com.moduta.billing.application.port.AlertPort;
import com.moduta.billing.application.port.AlertPort.UserAlert;
import com.moduta.billing.application.port.AlertPort.UserAlertType;
import com.moduta.billing.domain.copy.TenantSnapshot;
import com.moduta.billing.domain.copy.TenantSnapshotRepository;
import com.moduta.billing.domain.member.MemberRepository;
import com.moduta.billing.domain.member.WithdrawalLockRepository;
import com.moduta.billing.domain.pass.Pass;
import com.moduta.billing.domain.pass.PassRepository;
import com.moduta.billing.domain.succession.IssuableSuccession;
import com.moduta.billing.domain.succession.SuccessionRequestRepository;
import com.moduta.billing.domain.succession.SuccessionWaiting;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-BIL-23 이용권 승계(P1 승계 대기 발급). 지금 이용권이 끝나고 결제 대기 주문도 없어진 회원에게 먼저 받은 승계 대기부터 한 장씩 발급한다.
 *
 * <p>회원과 지자체마다 트랜잭션을 나눠, 하나가 실패해도 나머지를 계속하고 다음 확인 때 다시 한다. 승계 대기에서 바꾼 쪽만 발급하므로 두 pod가 함께 돌아도 한 장이다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IssueWaitingSuccessions {

    private static final int BATCH_SIZE = 100;
    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    private final SuccessionRequestRepository requests;
    private final MemberRepository members;
    private final WithdrawalLockRepository locks;
    private final TenantSnapshotRepository snapshots;
    private final PassRepository passes;
    private final AlertPort alerts;
    private final BusinessNumbers numbers;
    private final DatabaseTime databaseTime;
    private final TransactionTemplate transaction;

    public void execute() {
        @Nullable IssuableSuccession last = null;
        List<IssuableSuccession> found;
        do {
            found = requests.findIssuable(last, now(), BATCH_SIZE);
            for (IssuableSuccession issuable : found) {
                keepOnFailure(issuable);
                last = issuable;
            }
        } while (found.size() == BATCH_SIZE);
    }

    private void keepOnFailure(IssuableSuccession issuable) {
        LogContext.businessId(issuable.successionId());
        try {
            transaction.executeWithoutResult(status -> issueFirst(issuable.userId(), issuable.tenantId()));
        } catch (RuntimeException e) {
            log.warn("승계 대기를 발급하지 못해 그대로 두고 다음 확인 때 다시 합니다. 저장 번호 {}", issuable.successionId(), e);
        }
    }

    /** 찾은 뒤에 주문이나 탈퇴가 먼저 생겼으면 그대로 둔다(E4, D-BIL-65). */
    private void issueFirst(String userId, String tenantId) {
        members.insertIfAbsent(userId);
        members.findByIdForUpdate(userId);
        OffsetDateTime now = now();
        if (locks.isWithdrawingOrWithdrawn(userId) || requests.isBlocked(userId, tenantId, now)) {
            return;
        }
        for (SuccessionWaiting waiting : requests.findWaiting(userId, tenantId)) {
            if (!waiting.isExpired(now.toInstant())) {
                issue(userId, waiting, now);
                return;
            }
            requests.lapseIfWaiting(waiting.requestId(), now);
        }
    }

    private void issue(String userId, SuccessionWaiting waiting, OffsetDateTime now) {
        if (requests.issueIfWaiting(waiting.requestId(), now) == 0) {
            return;
        }
        Pass pass = Pass.issueSuccession(
                numbers.next(), userId, waiting.tenantId(), waiting.requestId(), waiting.terms(), now);
        passes.insert(pass);
        // 커밋할 때까지 중지·종료가 적용되지 못하게 잡는다. 그사이 적용되면 보유자 알림(F-BIL-22)이 이 이용권을 보지 못한다
        boolean isEnded = snapshots
                .findForShare(waiting.tenantId())
                .filter(TenantSnapshot::isEnded)
                .isPresent();
        if (!isEnded) {
            alertIssued(pass, waiting.successionId(), now);
        }
    }

    /** 2단계. 유효기간이 이미 흐르고 있으면 받는 쪽이 푸시로도 알린다. */
    private void alertIssued(Pass pass, String successionId, OffsetDateTime now) {
        @Nullable OffsetDateTime expiresAt = pass.getExpiresAt();
        Map<String, @Nullable Object> params = new LinkedHashMap<>();
        params.put("passId", pass.getPassId());
        params.put("isPeriodRunning", expiresAt != null);
        params.put(
                "expiresAt",
                expiresAt == null ? null : expiresAt.atZoneSameInstant(KOREA).toOffsetDateTime());
        alerts.requestUserAlert(new UserAlert(
                UserAlertType.BIL_SUCCESSION_PASS_ISSUED,
                pass.getUserId(),
                pass.getTenantId(),
                successionId,
                pass.getPassId(),
                now,
                params));
    }

    /** 회원 행을 기다린 뒤에 다시 읽는다. */
    private OffsetDateTime now() {
        return databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }
}
