package com.moduta.rental.regional.domain.rental;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 날짜별 대조에 주는 대여 한 건. EV-RNT-03과 같은 항목이다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class DailyRental {
    private final String rentalId;
    /** 탈퇴 확정으로 회원 번호를 지웠으면 null(D-RNT-222) */
    private final @Nullable String userId;

    private final OffsetDateTime startedAt;
    private final String rentStationId;
    private final OffsetDateTime dueAt;
    private final OffsetDateTime endedAt;
    private final @Nullable String returnStationId;
    private final String endReason;
    private final boolean lateReturn;
    private final boolean noCharge;
    private final boolean correction;
}
