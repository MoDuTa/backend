package com.moduta.billing.domain.charge;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** 받은 확정 차수 하나와 처리 결과. 같은 차수가 다시 오면 저장한 결과로 답한다. */
@Getter
@Entity
@IdClass(ChargeRevisionId.class)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ChargeRevision {
    @Id
    private String rentalId;

    @Id
    private long revision;

    /** 이벤트에 담긴 지자체 번호 */
    private String tenantId;

    /** 이 차수의 전체 확정 요금(원) */
    private int amount;

    private String endReason;

    /** 차수 2 이상에서 rental이 준 정정 원인 */
    private @Nullable String correctionCause;

    private boolean isNoChargeEnd;

    @Enumerated(EnumType.STRING)
    private ChargeRevisionResult result;

    @Enumerated(EnumType.STRING)
    private @Nullable ChargeRejectReason rejectReason;

    /** 결과를 저장한 시각. 보관 중이거나 반영하지 않고 끝낸 차수는 null */
    private @Nullable OffsetDateTime processedAt;

    private static ChargeRevision create(ChargeRevisionContent content, ChargeRevisionResult result) {
        ChargeRevision revision = new ChargeRevision();
        revision.rentalId = content.rentalId();
        revision.revision = content.revision();
        revision.tenantId = content.tenantId();
        revision.amount = content.amount();
        revision.endReason = content.endReason();
        revision.correctionCause = content.correctionCause();
        revision.isNoChargeEnd = content.isNoChargeEnd();
        revision.result = result;
        return revision;
    }

    /** 반영한 차수를 만든다. */
    public static ChargeRevision applied(ChargeRevisionContent content, OffsetDateTime processedAt) {
        ChargeRevision revision = create(content, ChargeRevisionResult.APPLIED);
        revision.processedAt = processedAt;
        return revision;
    }

    /** 최종 거절한 차수를 만든다. */
    public static ChargeRevision rejected(
            ChargeRevisionContent content, ChargeRejectReason rejectReason, OffsetDateTime processedAt) {
        ChargeRevision revision = create(content, ChargeRevisionResult.REJECTED);
        revision.rejectReason = rejectReason;
        revision.processedAt = processedAt;
        return revision;
    }

    /** 미납 결제가 끝날 때까지 보관할 정정을 만든다. */
    public static ChargeRevision held(ChargeRevisionContent content) {
        return create(content, ChargeRevisionResult.HELD);
    }

    /** 더 큰 차수를 이미 보관하고 있어 반영하지 않을 정정을 만든다. */
    public static ChargeRevision superseded(ChargeRevisionContent content) {
        return create(content, ChargeRevisionResult.SUPERSEDED);
    }

    public ChargeRevisionContent toContent() {
        return new ChargeRevisionContent(
                rentalId, revision, tenantId, amount, endReason, correctionCause, isNoChargeEnd);
    }

    /** 같은 차수에 금액이나 종료 사유가 다르면 운영에서 확인한다(F-BIL-17 E1). */
    public boolean hasSameContent(int otherAmount, String otherEndReason) {
        return amount == otherAmount && endReason.equals(otherEndReason);
    }
}
