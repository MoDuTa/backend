package com.moduta.billing.application.charge;

import com.moduta.billing.application.port.AlertPort;
import com.moduta.billing.application.port.AlertPort.OpsAlert;
import com.moduta.billing.application.port.AlertPort.OpsAlertType;
import com.moduta.billing.application.port.PaymentPort;
import com.moduta.billing.domain.CheckInterval;
import com.moduta.billing.domain.charge.DiffRefund;
import com.moduta.billing.domain.charge.DiffRefundRepository;
import com.moduta.billing.domain.opscase.OpsCaseTarget;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.persistence.DatabaseTime;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-BIL-21 미결 결제·환불 상태 확인(3·4단계 차액 환불, E1, E2). 저장해 둔 차액 환불을 payment에 요청하고, 결과를 모르면 같은 번호로 다시 요청한다.
 *
 * <p>같은 환불 사유 번호로는 한 번만 환불되므로 답을 모르면 몇 번이든 다시 부른다. payment를 부르는 동안에는 트랜잭션을 쥐지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CheckDiffRefunds {

    /** 한 회차에 한 지자체에서 볼 최대 건수(안) */
    private static final int LIMIT_PER_TENANT = 100;

    /** 이 시간이 지나면 새 건을 시작하지 않는다. 마지막 건이 응답을 3초 기다려도 잠금 54초 안에 끝난다 */
    private static final Duration TIME_LIMIT = Duration.ofSeconds(30);

    private final DiffRefundRepository diffRefunds;
    private final PaymentPort payments;
    private final ApplyDiffRefundResult applyDiffRefundResult;
    private final AlertPort alerts;
    private final DatabaseTime databaseTime;
    private final TransactionTemplate transaction;

    /** 한 건이 실패해도 나머지를 계속한다. 남은 건은 다음 회차가 이어서 본다. */
    public void execute() {
        OffsetDateTime startedAt = now();
        OffsetDateTime endsAt = startedAt.plus(TIME_LIMIT);
        List<DiffRefund> due = diffRefunds.findDueChecks(startedAt, LIMIT_PER_TENANT);
        for (int done = 0; done < due.size(); done++) {
            if (!now().isBefore(endsAt)) {
                log.warn("시간이 다 되어 차액 환불 {}건을 다음 회차로 넘깁니다", due.size() - done);
                return;
            }
            DiffRefund refund = due.get(done);
            try {
                check(refund, startedAt);
            } catch (RuntimeException e) {
                log.error("차액 환불 한 건을 확인하지 못했습니다. 나머지를 계속합니다. 환불 사유 {}", refund.getRefundReasonId(), e);
            }
        }
    }

    private void check(DiffRefund refund, OffsetDateTime startedAt) {
        LogContext.businessId(refund.getRefundReasonId());
        int checkCount = refund.countNextCheck();
        // 부르기 전에 다음 확인 시각을 저장한다. 부르다 멈추거나 예외가 나도 이 건이 앞자리를 차지해 나머지를 막지 않는다.
        // 매분 도는 회차의 시작 분에서 센다. 요청한 시각에서 세면 다음 회차가 몇 밀리초 차이로 건너뛴다
        OffsetDateTime nextCheckAt = startedAt.truncatedTo(ChronoUnit.MINUTES).plus(CheckInterval.after(checkCount));
        Integer claimed = transaction.execute(status -> diffRefunds.requestIfUnchanged(refund, now(), nextCheckAt));
        if (claimed == null || claimed == 0) {
            return;
        }
        try {
            request(refund);
        } catch (RuntimeException e) {
            // 결과를 저장하지 못하는 일이 되풀이돼도 아래에서 알릴 수 있게 여기서 멈추지 않는다
            log.error("차액 환불의 결과를 반영하지 못했습니다. 환불 사유 {}", refund.getRefundReasonId(), e);
        }
        if (CheckInterval.isOverdue(checkCount)) {
            transaction.executeWithoutResult(status -> alertOverdue(refund, checkCount));
        }
    }

    private void request(DiffRefund refund) {
        payments.requestRefund(
                        refund.getRefundReasonId(),
                        refund.getPaymentId(),
                        refund.getPaymentItemId(),
                        refund.getAmount())
                .ifPresent(applyDiffRefundResult::execute);
    }

    /** E2. 결과가 아직 확정되지 않았으면 ROOT에 한 번 알리고 확인을 계속한다. */
    private void alertOverdue(DiffRefund refund, int checkCount) {
        OffsetDateTime now = now();
        if (diffRefunds.markOpsAlertedIfOpen(refund.getRefundReasonId(), now) == 0) {
            return;
        }
        log.error("차액 환불의 결과를 {}회 확인해도 알 수 없습니다. 환불 사유 {}", checkCount, refund.getRefundReasonId());
        alerts.requestOpsAlert(new OpsAlert(
                OpsAlertType.BIL_CHECK_OVERDUE,
                refund.getTenantId(),
                refund.getRefundReasonId(),
                refund.getRefundReasonId(),
                now,
                Map.of("targetType", OpsCaseTarget.DIFF_REFUND.name(), "checkCount", checkCount)));
    }

    private OffsetDateTime now() {
        return databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }
}
