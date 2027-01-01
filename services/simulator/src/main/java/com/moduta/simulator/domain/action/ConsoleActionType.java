package com.moduta.simulator.domain.action;

/** 콘솔 조작의 종류(ERD 3.17). 구현한 기능이 남기는 것부터 둔다. */
public enum ConsoleActionType {
    KEY_LOAD,
    COMMON_KEY_SET,
    PLACE,
    PLACE_BULK,
    MOVE,
    LOCK,
    MOVE_LOCK,
    STOP,
    ANOMALY_ON,
    ANOMALY_OFF,
    FORCE_OPEN,
    REBOOT
}
