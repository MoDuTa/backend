package com.moduta.rental.central.domain.history;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 내역을 받은 중앙 이용 내역 한 건(ERD 3.40). 회원 번호는 가린 값만 담는다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RideHistory {
    private final String rideId;
    private final String tenantId;
    /** 탈퇴로 연결을 끊었으면 없다 */
    private final @Nullable String userMasked;

    private final String bikeNo;
    private final OffsetDateTime startedAt;
    /** 이관 대여는 없다 */
    private final @Nullable OffsetDateTime dueAt;

    private final OffsetDateTime endedAt;
    private final String rentStationId;
    private final @Nullable String returnStationId;
    private final @Nullable String rentStationName;
    private final @Nullable String returnStationName;
    private final EndReason endReason;
    /** 이관 대여와 보존 전의 대여는 없다 */
    private final @Nullable Boolean lateReturn;
    /** 요금 미확정과 이관 대여는 0이다 */
    private final int feeRevision;

    private final @Nullable Integer feeAmount;
    private final @Nullable String legacyFeeUnit;
    /** 그 지자체의 상세 조회처를 중앙으로 전환했는지 */
    private final boolean switched;
}
