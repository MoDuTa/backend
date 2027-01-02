package com.moduta.rental.regional.domain.report;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 그 대여로 자전거가 풀린 기록.
 *
 * @param isTemporary 임시잠금을 푼 기록인지. 아니면 대여를 시작할 때 푼 기록이다
 * @param occurredTo 풀린 시각 범위의 늦은 쪽. 그 부팅의 기준점이 없으면 null이다
 * @param earliestKnownAt 이른 쪽. 계산할 수 없으면 {@code latestKnownAt}과 같이 앞선 사건의 이른 쪽이다
 * @param latestKnownAt 늦은 쪽. 계산할 수 없으면 같은 단말의 앞선 사건 가운데 시각을 아는 마지막 사건의 늦은 쪽이다(R-RNT-06). 그런 사건도 없으면 null이다
 */
public record UnlockRecord(
        EventOrder order,
        boolean isTemporary,
        @Nullable OffsetDateTime occurredTo,
        @Nullable OffsetDateTime earliestKnownAt,
        @Nullable OffsetDateTime latestKnownAt) {}
