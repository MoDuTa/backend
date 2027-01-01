package com.moduta.prediction.domain;

import com.moduta.common.core.error.BusinessException;
import java.time.OffsetDateTime;
import java.util.Optional;

/**
 * 조회 기간(F-PRD-02). 예측 기준 시각으로 고른다.
 *
 * @param from 시작(포함)
 * @param to 끝(제외)
 */
public record QueryPeriod(OffsetDateTime from, OffsetDateTime to) {

    private static final int MAX_YEAR = 9999;

    /** ISO 형식은 DB가 담지 못하는 연도도 받으므로 먼저 거른다. */
    public QueryPeriod {
        if (isOutOfRange(from) || isOutOfRange(to)) {
            throw new BusinessException(PredictionErrorCode.PRD_INVALID_INPUT);
        }
        if (!from.isBefore(to)) {
            throw new BusinessException(PredictionErrorCode.PRD_INVALID_PERIOD);
        }
    }

    public boolean contains(OffsetDateTime time) {
        return !time.isBefore(from) && time.isBefore(to);
    }

    /** 보존 기간 안만 남긴다. 모두 지난 기간이면 비어 있다. */
    public Optional<QueryPeriod> retainedAt(OffsetDateTime now) {
        OffsetDateTime oldest = RecordRetention.oldest(now);
        if (!from.isBefore(oldest)) {
            return Optional.of(this);
        }
        return oldest.isBefore(to) ? Optional.of(new QueryPeriod(oldest, to)) : Optional.empty();
    }

    private static boolean isOutOfRange(OffsetDateTime time) {
        return time.getYear() < 1 || time.getYear() > MAX_YEAR;
    }
}
