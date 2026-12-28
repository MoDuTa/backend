package com.moduta.simulator.domain.device;

import com.moduta.simulator.domain.action.ConsoleActionType;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 콘솔로 하는 조작(F-SIM-03). */
@Getter
@RequiredArgsConstructor
public enum BikeOperation {
    MOVE(true, false, ConsoleActionType.MOVE),
    LOCK(false, true, ConsoleActionType.LOCK),
    MOVE_LOCK(true, true, ConsoleActionType.MOVE_LOCK),
    STOP(false, false, ConsoleActionType.STOP);

    private final boolean isMoving;
    private final boolean isLocking;
    private final ConsoleActionType actionType;
}
