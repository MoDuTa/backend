package com.moduta.simulator.domain.action;

import java.time.OffsetDateTime;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * 남길 콘솔 조작 하나(R-SIM-05). 개인키와 세션 키는 넣지 않는다.
 *
 * @param targetId 대상 번호. 대상 종류가 {@code PG}, {@code NONE}이면 null
 * @param bikeNo 조작 당시 그 가상 단말에 연결돼 있던 자전거
 * @param detail 조작 내용과 결과
 */
public record ConsoleAction(
        String operatorId,
        ConsoleActionType actionType,
        ConsoleTargetType targetType,
        @Nullable String targetId,
        @Nullable String bikeNo,
        Map<String, Object> detail,
        OffsetDateTime actedAt) {}
