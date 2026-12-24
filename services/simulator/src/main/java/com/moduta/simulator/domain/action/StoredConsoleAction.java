package com.moduta.simulator.domain.action;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * 저장된 콘솔 조작. 아직 만들지 않은 기능의 조작 종류도 그대로 보여 주려고 종류를 문자열로 읽는다.
 *
 * @param actionId 기록 순번. 정렬에만 쓰고 밖에 내보내지 않는다
 */
public record StoredConsoleAction(
        long actionId,
        String operatorId,
        String actionType,
        String targetType,
        @Nullable String targetId,
        @Nullable String bikeNo,
        @Nullable JsonNode detail,
        OffsetDateTime actedAt) {}
