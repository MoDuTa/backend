package com.moduta.report.domain.closure;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** F-RPT-07 종결 사건 중복 방지 INSERT 및 종결 건수 갱신 확장. */
public interface ClosureEventRepositoryCustom {

    Optional<Long> insertIntakeDoneIfAbsent(
            String bikeNo, Instant completedAt, String intakeId, String centerId, UUID sourceEventId);

    Optional<Long> insertLongUnrecoveredIfAbsent(String bikeNo, Instant changedAt, long changeSeq, UUID sourceEventId);

    Optional<Long> insertBreakdownClearedIfAbsent(String bikeNo, Instant submittedAt, UUID sourceEventId);

    void updateClosedCount(long closureEventId, int closedCount);

    void incrementClosedCount(long closureEventId);
}
