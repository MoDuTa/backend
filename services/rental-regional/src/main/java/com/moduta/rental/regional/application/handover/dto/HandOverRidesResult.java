package com.moduta.rental.regional.application.handover.dto;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 상세를 넘기고 검증한 결과
 *
 * @param verification 마지막으로 확정한 차수. 이미 조회를 전환해 검증하지 않았으면 없다
 * @param unknownStationIds station에 없어 이름 없이 넘긴 대여소
 */
public record HandOverRidesResult(@Nullable CentralVerification verification, List<String> unknownStationIds) {}
