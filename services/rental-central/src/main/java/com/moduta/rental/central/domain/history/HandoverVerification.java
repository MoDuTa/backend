package com.moduta.rental.central.domain.history;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 확정한 인수 검증 한 차수(ERD 3.43). 검증한 담당자의 계정 번호는 담지 않는다.
 *
 * @param isPassed 통과한 뒤 무효로 한 차수도 참이다
 * @param invalidatedAt 무효로 한 시각
 * @param switchedAt 이 차수로 조회를 전환한 시각. 되돌리면 비워진다
 */
public record HandoverVerification(
        long endAppliedNo,
        int verifyRound,
        boolean isPassed,
        OffsetDateTime verifiedAt,
        int sourceCount,
        int receivedCount,
        int missingCount,
        int mismatchCount,
        HandoverQueryResults queryResults,
        @Nullable OffsetDateTime invalidatedAt,
        @Nullable OffsetDateTime switchedAt) {}
