package com.moduta.rental.regional.domain.lock;

import com.moduta.rental.regional.domain.device.EventRef;
import com.moduta.rental.regional.domain.device.StatusReport.BeaconId;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 잠금 한 건의 판정 기록(ERD 3.9).
 *
 * @param verdict 반납 판정. 상태를 바꾸지 않은 잠금은 판정하지 않아 null일 수 있다
 * @param otherBeacon 함께 인식한 다른 지자체 비콘
 */
public record LockJudgement(
        EventRef event,
        String bikeNo,
        String rentalId,
        LockResult result,
        @Nullable ReturnVerdict verdict,
        @Nullable BeaconId otherBeacon,
        OffsetDateTime lockedAt,
        OffsetDateTime judgedAt) {}
