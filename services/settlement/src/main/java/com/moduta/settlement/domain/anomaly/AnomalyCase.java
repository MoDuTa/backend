package com.moduta.settlement.domain.anomaly;

import com.moduta.settlement.domain.RecordSource;
import java.time.LocalDate;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * 반영하지 않고 격리한 수납이나 환불 하나(ERD 3.6)
 *
 * @param targetId 수납이면 항목 번호, 환불이면 환불 번호
 * @param paymentId 환불이면 원 결제의 번호
 * @param paymentItemId 환불이면 원 수납 항목의 번호
 * @param received 받은 값 그대로. 이름은 payment 이벤트의 필드 이름이고 회원 번호는 넣지 않는다
 */
public record AnomalyCase(
        AnomalyTarget target,
        String targetId,
        AnomalyReason reason,
        String paymentId,
        String paymentItemId,
        String tenantId,
        LocalDate settlementMonth,
        Map<String, @Nullable Object> received,
        RecordSource source) {}
