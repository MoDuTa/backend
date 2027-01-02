package com.moduta.rental.regional.domain.bike;

import org.jspecify.annotations.Nullable;

/**
 * 관리자가 자전거를 처리하면서 이용 상태 변경 이력에 남기는 기록.
 *
 * @param adminId 처리한 관리자 계정 번호
 * @param memo 적지 않았으면 없다
 */
public record AdminNote(String adminId, @Nullable String memo) {}
