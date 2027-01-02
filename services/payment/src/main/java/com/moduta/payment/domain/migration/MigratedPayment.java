package com.moduta.payment.domain.migration;

import com.moduta.payment.domain.payment.PaymentStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** 지자체가 모두타로 옮겨 오기 전에 기존 서비스에서 끝난 결제 한 건(ERD 3.6). 저장한 뒤에는 바꾸지 않는다(R-PAY-07). */
@Getter
@Entity
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MigratedPayment {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");
    private static final int RETENTION_YEARS = 5;

    @Id
    private String paymentId;

    private String reflectRequestId;
    private String tenantId;
    private String userId;
    private String legacyOrgId;
    private String sourceSystemId;
    private String legacyPaymentId;
    private @Nullable String sourcePassId;
    private String productName;
    private int amount;
    private OffsetDateTime closedAt;

    @Enumerated(EnumType.STRING)
    private TimePrecision closedAtPrecision;

    private String legacyMethod;
    private String methodType;

    /** 완료된 결제만 받으므로 늘 성공이다. 환불한 결제도 같다. */
    @Enumerated(EnumType.STRING)
    @Builder.Default
    private PaymentStatus status = PaymentStatus.SUCCEEDED;

    /** 환불한 결제만 있다. 정밀도, 금액과 함께 있거나 함께 없다. */
    private @Nullable OffsetDateTime refundCompletedAt;

    @Enumerated(EnumType.STRING)
    private @Nullable TimePrecision refundCompletedAtPrecision;

    private @Nullable Integer refundAmount;
    private String contentHash;

    @Column(name = "created_at")
    private OffsetDateTime savedAt;

    /** 결제 시각과 환불 시각 중 늦은 때부터 한국 시간으로 5년이 지났는지(D-PAY-28). */
    public boolean isRetentionOverAt(OffsetDateTime now) {
        OffsetDateTime last =
                refundCompletedAt == null || refundCompletedAt.isBefore(closedAt) ? closedAt : refundCompletedAt;
        return !now.toInstant()
                .isBefore(
                        last.atZoneSameInstant(KOREA).plusYears(RETENTION_YEARS).toInstant());
    }
}
