package com.moduta.simulator.application.device.dto;

import com.moduta.simulator.domain.action.ConsoleTargetType;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-SIM-05 시뮬레이터 상태 조회. 조작 기록을 찾는 조건. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListConsoleActionsCommand {
    private final @Nullable String bikeNo;
    private final @Nullable ConsoleTargetType targetType;
    private final @Nullable String targetId;
    private final @Nullable String cursor;
    private final int size;
}
