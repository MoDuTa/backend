package com.moduta.rental.central.domain.handover;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 확정한 인수 검증 한 차수(ERD 3.43). 검증한 담당자의 계정 번호는 담지 않는다.
 *
 * @param baseAt 원본을 읽은 기준 시각
 * @param isPassed 통과한 뒤 무효로 한 차수도 참이다
 * @param invalidatedAt 무효로 한 시각
 * @param switchedAt 이 차수로 조회를 전환한 시각. 되돌리면 비워진다
 */
public record HandoverVerification(
        long endAppliedNo,
        int verifyRound,
        OffsetDateTime baseAt,
        boolean isPassed,
        OffsetDateTime verifiedAt,
        int sourceCount,
        int receivedCount,
        int missingCount,
        int mismatchCount,
        HandoverQueryResults queryResults,
        @Nullable OffsetDateTime invalidatedAt,
        @Nullable OffsetDateTime switchedAt) {

    /** 같은 원본으로 확정한 것인지. 아니면 같은 차수를 다른 원본으로 다시 쓰려는 것이다(D-RNT-210). */
    public boolean isSameSource(OffsetDateTime otherBaseAt, int otherSourceCount) {
        return baseAt.isEqual(otherBaseAt) && sourceCount == otherSourceCount;
    }
}
