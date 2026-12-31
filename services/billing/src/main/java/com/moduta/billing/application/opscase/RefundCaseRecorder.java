package com.moduta.billing.application.opscase;

import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand.Completed;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand.Failed;
import com.moduta.billing.application.port.AlertPort;
import com.moduta.billing.application.port.AlertPort.OpsAlert;
import com.moduta.billing.application.port.AlertPort.OpsAlertType;
import com.moduta.billing.domain.opscase.OpsCase;
import com.moduta.billing.domain.opscase.OpsCaseRepository;
import com.moduta.billing.domain.opscase.OpsCaseTarget;
import com.moduta.billing.domain.opscase.OpsCaseType;
import com.moduta.common.core.number.BusinessNumbers;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 저장한 것과 맞지 않아 반영하지 않은 환불 결과를 사람이 확인할 건으로 남기고 담당자에게 알린다(F-BIL-19 E1). 같은 시도는 한 건이다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class RefundCaseRecorder {

    private final OpsCaseRepository opsCases;
    private final AlertPort alerts;
    private final BusinessNumbers numbers;

    /** 환불을 요청할 때 저장한 것 */
    public record Saved(String tenantId, String userId, Map<String, ?> detail) {}

    /**
     * 확인할 건을 열고 담당자에게 알린다. 이미 열려 있으면 다시 알리지 않는다.
     *
     * @param saved 환불 시도를 찾지 못했으면 null
     */
    public void recordMismatch(
            OpsCaseTarget target, ApplyRefundResultCommand result, @Nullable Saved saved, OffsetDateTime now) {
        @Nullable String tenantId = saved == null ? result.getTenantId() : saved.tenantId();
        Map<String, @Nullable Object> detail = new LinkedHashMap<>();
        detail.put("received", describe(result));
        detail.put("saved", saved == null ? null : saved.detail());
        String caseId = numbers.next();
        int inserted = opsCases.insertIfAbsent(new OpsCase(
                caseId,
                OpsCaseType.RESULT_MISMATCH,
                target,
                result.getRefundReasonId(),
                tenantId,
                saved == null ? result.getUserId() : saved.userId(),
                detail,
                now));
        if (inserted == 0) {
            return;
        }
        log.error("환불 결과가 저장한 것과 맞지 않아 반영하지 않았습니다. 대상 {}, 환불 사유 {}", target, result.getRefundReasonId());
        alerts.requestOpsAlert(new OpsAlert(
                OpsAlertType.BIL_REFUND_RESULT_MISMATCH,
                tenantId,
                caseId,
                result.getRefundReasonId(),
                now,
                Map.of("caseType", OpsCaseType.RESULT_MISMATCH.name(), "targetType", target.name())));
    }

    private static Map<String, @Nullable Object> describe(ApplyRefundResultCommand result) {
        Map<String, @Nullable Object> received = new LinkedHashMap<>();
        received.put("paymentId", result.getPaymentId());
        received.put("paymentItemId", result.getPaymentItemId());
        received.put("userId", result.getUserId());
        received.put("tenantId", result.getTenantId());
        switch (result.getOutcome()) {
            case Completed completed -> {
                received.put("status", "COMPLETED");
                received.put("paymentRefundId", completed.paymentRefundId());
                received.put("amount", completed.amount());
                received.put("cardCancelAmount", completed.cardCancelAmount());
                received.put("mileageRestoreAmount", completed.mileageRestoreAmount());
                received.put("completedAt", completed.completedAt().toString());
            }
            case Failed failed -> {
                received.put("status", "FAILED");
                received.put("paymentRefundId", failed.paymentRefundId());
                received.put("amount", failed.amount());
                received.put("failReason", failed.failReason());
                received.put("declineReason", failed.declineReason());
            }
        }
        return received;
    }
}
