package com.moduta.billing.domain.pass;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import java.time.Instant;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** 회원이 한 지자체에서 쓰는 이용권(R-BIL-03). */
@Getter
@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Pass {

    @Id
    private String passId;

    private String userId;
    private String tenantId;

    /** 1회 이용 시간(분) */
    private int rideMinutes;

    private OffsetDateTime issuedAt;

    /** 첫 유효 대여 때 정해진다. 사용 전이면 null */
    private @Nullable OffsetDateTime expiresAt;

    @Enumerated(EnumType.STRING)
    private PassStatus status;

    public boolean isOwnedBy(String otherUserId, String otherTenantId) {
        return userId.equals(otherUserId) && tenantId.equals(otherTenantId);
    }

    /** 만료 시각이 되면 만료다. */
    public boolean isExpired(Instant now) {
        return expiresAt != null && !expiresAt.toInstant().isAfter(now);
    }

    /** 대여할 수 있으면 null */
    public @Nullable RentalRejectReason findRejectReason(Instant now) {
        return switch (status) {
            case ISSUED -> isExpired(now) ? RentalRejectReason.PASS_EXPIRED : null;
            case REFUNDING -> RentalRejectReason.PASS_REFUNDING;
            case REFUNDED, VOID -> RentalRejectReason.PASS_NOT_FOUND;
        };
    }
}
