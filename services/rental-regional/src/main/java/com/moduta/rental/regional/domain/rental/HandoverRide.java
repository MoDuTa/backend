package com.moduta.rental.regional.domain.rental;

import com.moduta.rental.regional.domain.report.UserReport;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 철거 전에 중앙으로 넘길 대여 한 건의 상세(F-RNT-34). 이관 대여면 반납 예정 시각과 늦은 반납 표시가 없다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class HandoverRide {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");
    /** 대여와 이관 대여의 보존 기간(안)(ERD 6장) */
    private static final int RETENTION_YEARS = 5;

    private final String rideId;
    /** 탈퇴로 연결을 끊었으면 없다 */
    private final @Nullable String userId;

    private final String bikeNo;
    private final OffsetDateTime startedAt;
    private final @Nullable OffsetDateTime dueAt;
    private final OffsetDateTime endedAt;
    private final String rentStationId;
    private final @Nullable String returnStationId;
    private final EndReason endReason;
    private final @Nullable Boolean lateReturn;
    private final int feeRevision;
    private final @Nullable Integer feeAmount;
    private final @Nullable String legacyFeeUnit;
    private final List<RentalFee> fees;
    private final List<UserReport> reports;
    /** 보존 기간을 세기 시작하는 시각. 대여는 종료 시각, 이관 대여는 저장한 시각이다 */
    private final OffsetDateTime retainedFrom;

    /** 원본의 보존 만료 시각. 중앙은 이 값을 그대로 써서 기한을 늘리지 않는다(D-RNT-153). */
    public OffsetDateTime retainUntil() {
        return retainedFrom.atZoneSameInstant(KOREA).plusYears(RETENTION_YEARS).toOffsetDateTime();
    }
}
