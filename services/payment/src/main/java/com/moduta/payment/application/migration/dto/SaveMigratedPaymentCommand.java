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

    /** 내용의 해시(ERD 3.6). 같은 원본이 다른 반영 요청 번호나 다시 참여해 바뀐 지자체 번호로 올 수 있어 두 번호는 넣지 않는다. */
    public String contentHash() {
        return ContentHash.of(
                userId,
                legacyOrgId,
                sourceSystemId,
                legacyPaymentId,
                sourcePassId,
                productName,
                amount,
                closedAt,
                closedAtPrecision,
                legacyMethod,
                methodType,
                refundCompletedAt,
                refundCompletedAtPrecision,
                refundAmount);
    }
}
