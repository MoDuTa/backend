package com.moduta.rental.regional.domain.rental;

import com.moduta.rental.regional.domain.bike.UsageStatus;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 조회에 쓰는 대여 한 건. 자전거의 이용 상태와 최신 차수의 요금을 함께 읽고, 회원 번호는 가린 값만 담는다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RentalRecord {
    private final String rentalId;
    private final String bikeNo;
    /** 탈퇴로 연결을 끊었으면 없다 */
    private final @Nullable String userMasked;

    private final RentalStatus status;
    /** 진행 중인 대여에만 있다 */
    private final @Nullable UsageStatus usageStatus;

    private final OffsetDateTime startedAt;
    /** 이관 대여는 없다 */
    private final @Nullable OffsetDateTime dueAt;

    private final @Nullable OffsetDateTime endedAt;
    private final String rentStationId;
    private final @Nullable String returnStationId;
    private final @Nullable EndReason endReason;
    /** 요금 미확정과 이관 대여는 0이다 */
    private final int feeRevision;

    private final @Nullable Integer feeAmount;
    private final boolean theftHold;
    private final @Nullable Boolean lateReturn;
    private final boolean feePending;
    private final @Nullable OffsetDateTime theftConvertedAt;

    /** 자전거가 이 대여로 지금 대여 중인지. 임시잠금은 아니다. */
    public boolean isRidingNow() {
        return usageStatus == UsageStatus.RIDING;
    }
}
