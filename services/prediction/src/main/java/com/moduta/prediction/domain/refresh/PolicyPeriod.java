package com.moduta.prediction.domain.refresh;

import java.time.OffsetDateTime;

/**
 * 한 회차의 정책이 유효한 구간과 순번(D-PRD-19).
 *
 * @param policySeq 받는 쪽이 앞뒤를 가리는 정책 순번
 * @param validFrom 시작(포함). 예측 기준 시각이거나, 응답이 늦었으면 저장한 시각
 * @param validUntil 끝(제외). 다음 10분 경계
 */
public record PolicyPeriod(
        OffsetDateTime baseAt, long policySeq, OffsetDateTime validFrom, OffsetDateTime validUntil) {}
