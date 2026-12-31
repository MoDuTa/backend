package com.moduta.payment.application.migration.dto;

import com.moduta.payment.domain.ContentHash;
import com.moduta.payment.domain.migration.TimePrecision;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-PAY-10 기존 서비스 결제 저장. 환불의 세 값은 함께 있거나 함께 없다. */
@Getter
@Builder(toBuilder = true)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class SaveMigratedPaymentCommand {
    private final String reflectRequestId;
    private final String userId;
    private final String tenantId;
    private final String legacyOrgId;
    private final String sourceSystemId;
    private final String legacyPaymentId;
    private final @Nullable String sourcePassId;
    private final String productName;
    private final int amount;
    private final OffsetDateTime closedAt;
    private final TimePrecision closedAtPrecision;
    private final String legacyMethod;
    private final String methodType;
    private final @Nullable OffsetDateTime refundCompletedAt;
    private final @Nullable TimePrecision refundCompletedAtPrecision;
    private final @Nullable Integer refundAmount;

    /** 기존 자료에서 온 값의 해시(ERD 3.6). 원본이 그대로여도 달라질 수 있는 반영 요청 번호, 지자체 번호, 회원 번호, 결제 수단 분류는 넣지 않는다(D-PAY-27). */
    public String contentHash() {
        return ContentHash.of(
                legacyOrgId,
                sourceSystemId,
                legacyPaymentId,
                sourcePassId,
                productName,
                amount,
                closedAt,
                closedAtPrecision,
                legacyMethod,
                refundCompletedAt,
                refundCompletedAtPrecision,
                refundAmount);
    }
}
