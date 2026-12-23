package com.moduta.simulator.domain.device;

/** 놓지 못한 가상 자전거(F-SIM-02 E1·E2). */
public record PlacementFailure(String bikeNo, Reason reason) {

    public enum Reason {
        /** 식별번호가 연결된 가상 단말이 없음 */
        NOT_LINKED,
        /** 열려 있거나 세션이 있어 대여 중일 수 있음 */
        OPEN_OR_IN_SESSION
    }
}
