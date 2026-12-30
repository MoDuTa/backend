package com.moduta.billing.application.charge.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-BIL-17 대여 요금 확정과 미납 등록. rental이 확정한 요금. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ApplyChargeCommand {
    /** 이벤트 봉투의 지자체 번호 */
    private final String tenantId;

    private final String rentalId;
    private final String rentRequestId;

    /** 탈퇴가 확정된 회원의 대여면 null */
    private final @Nullable String userId;

    private final String passId;

    /** 확정 차수. 1이 첫 확정이다 */
    private final long revision;

    /** 그 차수의 전체 확정 요금(원) */
    private final int amount;

    private final String endReason;
    private final OffsetDateTime startedAt;

    /** 잠금이 풀리지 않아 타지 못한 대여인지. 이용권 사용에서도 뺀다 */
    private final boolean isNoCharge;

    private final @Nullable String correctionCause;
}
