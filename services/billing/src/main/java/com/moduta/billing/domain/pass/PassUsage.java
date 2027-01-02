package com.moduta.billing.domain.pass;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** 대여 요청 하나의 이용권 사용 기록. 대여 요청 번호가 멱등 키다. */
@Getter
@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PassUsage {

    @Id
    private String rentRequestId;

    private String passId;
    private String userId;
    private String tenantId;

    @Enumerated(EnumType.STRING)
    private PassUsageStatus status;

    private @Nullable String rentalId;

    /** 사용 표시 없이 해제나 확정이 먼저 온 요청은 null */
    private @Nullable OffsetDateTime markedAt;

    private PassUsage(String rentRequestId, Pass pass, OffsetDateTime markedAt) {
        this.rentRequestId = rentRequestId;
        this.passId = pass.getPassId();
        this.userId = pass.getUserId();
        this.tenantId = pass.getTenantId();
        this.status = PassUsageStatus.MARKED;
        this.markedAt = markedAt;
    }

    /** 대여 직전의 사용 표시를 만든다. */
    public static PassUsage create(String rentRequestId, Pass pass, OffsetDateTime markedAt) {
        return new PassUsage(rentRequestId, pass, markedAt);
    }

    public boolean hasSameRequest(String otherUserId, String otherTenantId, String otherPassId) {
        return userId.equals(otherUserId) && tenantId.equals(otherTenantId) && passId.equals(otherPassId);
    }

    public boolean isReleased() {
        return status == PassUsageStatus.RELEASED;
    }

    /** 대여가 확정됐거나 요금 없이 끝났는지. 해제는 늦게 온 확정이 되돌릴 수 있어 끝난 것이 아니다(D-BIL-29). */
    public boolean isRideRecorded() {
        return status == PassUsageStatus.USED || status == PassUsageStatus.INVALID;
    }
}
