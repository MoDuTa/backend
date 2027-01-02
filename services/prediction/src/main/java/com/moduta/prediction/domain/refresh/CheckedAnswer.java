package com.moduta.prediction.domain.refresh;

import java.util.List;

/**
 * 검증한 응답.
 *
 * @param results 저장할 결과
 * @param holds AI가 보류한 대여소
 * @param omissions 빠졌거나 값이 규칙에 어긋나 버린 것
 */
public record CheckedAnswer<R>(List<R> results, List<StationHold> holds, List<Omission> omissions) {}
