package com.moduta.payment.domain.history;

import com.moduta.payment.domain.abnormalcancel.AbnormalCancel;
import com.moduta.payment.domain.abnormalcancel.AbnormalCancelResult;
import com.moduta.payment.domain.payment.Payment;
import com.moduta.payment.domain.payment.PaymentStatus;
import com.moduta.payment.domain.refund.Refund;
import com.moduta.payment.domain.refund.RefundStatus;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** 상태 변경 이력 한 줄. 넣기만 하고 고치지 않는다. */
@Getter
@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class StatusHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private @Nullable Long historyId;

    @Enumerated(EnumType.STRING)
    private TargetType targetType;

    private String targetId;
    private String tenantId;

    /** 처음 만들 때는 null */
    private @Nullable String fromStatus;

    private String toStatus;

    @Enumerated(EnumType.STRING)
    private ActorType actorType;

    /** 시민이 바꾼 줄에만 회원 번호가 있다. */
    private @Nullable String actorId;

    private OffsetDateTime occurredAt;

    private StatusHistory(
            TargetType targetType,
            String targetId,
            String tenantId,
            @Nullable Enum<?> fromStatus,
            Enum<?> toStatus,
            ActorType actorType,
            @Nullable String actorId,
            OffsetDateTime occurredAt) {
        this.targetType = targetType;
        this.targetId = targetId;
        this.tenantId = tenantId;
        this.fromStatus = fromStatus == null ? null : fromStatus.name();
        this.toStatus = toStatus.name();
        this.actorType = actorType;
        this.actorId = actorId;
        this.occurredAt = occurredAt;
    }

    /** 상태를 바꾼 다음의 결제로 만든다. */
    public static StatusHistory create(
            Payment payment, @Nullable PaymentStatus fromStatus, ActorType actorType, OffsetDateTime occurredAt) {
        return new StatusHistory(
                TargetType.PAYMENT,
                payment.getPaymentId(),
                payment.getTenantId(),
                fromStatus,
                payment.getStatus(),
                actorType,
                actorType == ActorType.CITIZEN ? payment.getUserId() : null,
                occurredAt);
    }

    /** 상태를 바꾼 다음의 환불로 만든다. 시민이 직접 바꾸는 일은 없다. */
    public static StatusHistory create(
            Refund refund, @Nullable RefundStatus fromStatus, ActorType actorType, OffsetDateTime occurredAt) {
        return new StatusHistory(
                TargetType.REFUND,
                refund.getRefundId(),
                refund.getTenantId(),
                fromStatus,
                refund.getStatus(),
                actorType,
                null,
                occurredAt);
    }

    /** 이상 취소의 결과가 {@code toResult}로 바뀐 이력. 발견도 확정도 시스템이 한다. */
    public static StatusHistory create(
            AbnormalCancel cancel,
            @Nullable AbnormalCancelResult fromResult,
            AbnormalCancelResult toResult,
            OffsetDateTime occurredAt) {
        return new StatusHistory(
                TargetType.ABNORMAL_CANCEL,
                cancel.getPaymentId(),
                cancel.getTenantId(),
                fromResult,
                toResult,
                ActorType.SYSTEM,
                null,
                occurredAt);
    }
}
