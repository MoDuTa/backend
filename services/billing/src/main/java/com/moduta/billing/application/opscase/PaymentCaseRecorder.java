package com.moduta.billing.application.opscase;

import com.moduta.billing.application.pass.dto.ApplyPaymentResultCommand;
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
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 저장한 것과 맞지 않아 반영하지 않은 결제 결과를 사람이 확인할 건으로 남기고 담당자에게 알린다(F-BIL-18 E1). 같은 대상의 같은 문제는 한 건이다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class PaymentCaseRecorder {

    private final OpsCaseRepository opsCases;
    private final AlertPort alerts;
    private final BusinessNumbers numbers;

    /** 결제를 요청할 때 저장한 것 */
    public record Saved(String tenantId, String userId, Map<String, ?> detail) {}

    /**
     * 확인할 건을 열고 담당자에게 알린다. 이미 열려 있으면 다시 알리지 않는다.
     *
     * @param saved 원 업무를 찾지 못했으면 null
     */
    public void record(
            OpsCaseType type,
            OpsCaseTarget target,
            ApplyPaymentResultCommand result,
            @Nullable Saved saved,
            OffsetDateTime now) {
        String tenantId = saved == null ? result.getTenantId() : saved.tenantId();
        String caseId = numbers.next();
        Map<String, @Nullable Object> detail = new LinkedHashMap<>();
        detail.put("received", describe(result));
        detail.put("saved", saved == null ? null : saved.detail());
        int inserted = opsCases.insertIfAbsent(new OpsCase(
                caseId,
                type,
                target,
                result.getSourceId(),
                tenantId,
                saved == null ? result.getUserId() : saved.userId(),
                detail,
                now));
        if (inserted == 0) {
            return;
        }
        log.error("결제 결과가 저장한 것과 맞지 않아 반영하지 않았습니다. 종류 {}, 대상 {}, 결제 {}", type, target, result.getPaymentId());
        alerts.requestOpsAlert(new OpsAlert(
                OpsAlertType.BIL_PAYMENT_RESULT_MISMATCH,
                tenantId,
                caseId,
                result.getSourceId(),
                now,
                Map.of("caseType", type.name(), "targetType", target.name())));
    }

    private static Map<String, Object> describe(ApplyPaymentResultCommand result) {
        Map<String, Object> received = new LinkedHashMap<>();
        received.put("paymentId", result.getPaymentId());
        received.put("status", result.getOutcome().name());
        received.put("closedAt", result.getClosedAt().toString());
        received.put("userId", result.getUserId());
        received.put("tenantId", result.getTenantId());
        received.put("items", describeItems(result.getItems()));
        return received;
    }

    private static List<Map<String, Object>> describeItems(List<ApplyPaymentResultCommand.Item> items) {
        return items.stream()
                .map(item -> Map.<String, Object>of(
                        "paymentItemId", item.paymentItemId(),
                        "itemType", item.itemType(),
                        "sourceItemId", item.sourceItemId(),
                        "amount", item.amount()))
                .toList();
    }
}
