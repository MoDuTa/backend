package com.moduta.settlement.application.anomaly;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.settlement.application.collection.dto.ReflectCollectionCommand;
import com.moduta.settlement.application.port.AlertPort;
import com.moduta.settlement.application.port.AlertPort.OpsAlert;
import com.moduta.settlement.application.port.AlertPort.OpsAlertType;
import com.moduta.settlement.application.refund.dto.ReflectRefundCommand;
import com.moduta.settlement.domain.anomaly.AnomalyCase;
import com.moduta.settlement.domain.anomaly.AnomalyCaseRepository;
import com.moduta.settlement.domain.anomaly.AnomalyReason;
import com.moduta.settlement.domain.anomaly.AnomalyTarget;
import com.moduta.settlement.domain.monthly.SettlementMonth;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 반영하지 않은 수납과 환불을 이상 건으로 격리하고 ROOT에 알린다(F-SET-04 E1·E2, F-SET-05 E1·E3). 같은 건을 다시 받으면 횟수만 올린다(D-SET-15). */
@Slf4j
@Component
@RequiredArgsConstructor
public class AnomalyRecorder {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    private final AnomalyCaseRepository anomalies;
    private final AlertPort alerts;
    private final BusinessNumbers numbers;
    private final DatabaseTime databaseTime;

    public void isolate(ReflectCollectionCommand payment, ReflectCollectionCommand.Item item, AnomalyReason reason) {
        Map<String, @Nullable Object> received = new LinkedHashMap<>();
        received.put("paymentId", payment.getPaymentId());
        received.put("paymentItemId", item.paymentItemId());
        received.put("tenantId", payment.getTenantId());
        received.put("itemType", item.itemType().name());
        received.put("amount", item.amount());
        received.put("cardAmount", item.cardAmount());
        received.put("mileageAmount", item.mileageAmount());
        received.put("closedAt", toKoreanTime(payment.getClosedAt()));
        isolate(new AnomalyCase(
                AnomalyTarget.COLLECTION,
                item.paymentItemId(),
                reason,
                payment.getPaymentId(),
                item.paymentItemId(),
                payment.getTenantId(),
                SettlementMonth.of(payment.getClosedAt()),
                received,
                payment.getSource()));
    }

    public void isolate(ReflectRefundCommand refund, AnomalyReason reason) {
        Map<String, @Nullable Object> received = new LinkedHashMap<>();
        received.put("refundId", refund.getRefundId());
        received.put("paymentId", refund.getPaymentId());
        received.put("paymentItemId", refund.getPaymentItemId());
        received.put("tenantId", refund.getTenantId());
        received.put("itemType", refund.getItemType().name());
        received.put("amount", refund.getAmount());
        received.put("cardCancelAmount", refund.getCardCancelAmount());
        received.put("mileageRestoreAmount", refund.getMileageRestoreAmount());
        received.put("completedAt", toKoreanTime(refund.getCompletedAt()));
        isolate(new AnomalyCase(
                AnomalyTarget.REFUND,
                refund.getRefundId(),
                reason,
                refund.getPaymentId(),
                refund.getPaymentItemId(),
                refund.getTenantId(),
                SettlementMonth.of(refund.getCompletedAt()),
                received,
                refund.getSource()));
    }

    private void isolate(AnomalyCase anomaly) {
        OffsetDateTime now = databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
        if (anomalies.record(anomaly, now) > 1) {
            return;
        }
        log.error(
                "수납이나 환불을 반영하지 않고 격리했습니다. 종류 {}, 대상 {}, 까닭 {}", anomaly.target(), anomaly.targetId(), anomaly.reason());
        alerts.requestOpsAlert(new OpsAlert(
                OpsAlertType.SET_ANOMALY_ISOLATED,
                anomaly.tenantId(),
                numbers.next(),
                anomaly.targetId(),
                now,
                Map.of(
                        "tenantId", anomaly.tenantId(),
                        "settlementMonth",
                                YearMonth.from(anomaly.settlementMonth()).toString(),
                        "targetType", anomaly.target().name(),
                        "reason", anomaly.reason().name(),
                        "source", anomaly.source().name())));
    }

    private static OffsetDateTime toKoreanTime(OffsetDateTime time) {
        return time.atZoneSameInstant(KOREA).toOffsetDateTime();
    }
}
