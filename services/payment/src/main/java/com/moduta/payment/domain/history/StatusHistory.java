package com.moduta.payment.domain.history;

import com.moduta.payment.domain.payment.Payment;
import com.moduta.payment.domain.payment.PaymentStatus;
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
            Payment payment, @Nullable PaymentStatus fromStatus, ActorType actorType, OffsetDateTime occurredAt) {
        this.targetType = TargetType.PAYMENT;
        this.targetId = payment.getPaymentId();
        this.tenantId = payment.getTenantId();
        this.fromStatus = fromStatus == null ? null : fromStatus.name();
        this.toStatus = payment.getStatus().name();
        this.actorType = actorType;
        this.actorId = actorType == ActorType.CITIZEN ? payment.getUserId() : null;
        this.occurredAt = occurredAt;
    }

    /** 상태를 바꾼 다음의 결제로 만든다. */
    public static StatusHistory create(
            Payment payment, @Nullable PaymentStatus fromStatus, ActorType actorType, OffsetDateTime occurredAt) {
        return new StatusHistory(payment, fromStatus, actorType, occurredAt);
    }
}
