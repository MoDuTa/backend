package com.moduta.rental.regional.application.copy.dto;

/**
 * 판정을 막은 사본 한 건.
 *
 * @param kind 무엇으로 찾는지
 * @param id 자전거 식별번호, 대여소 번호, 비콘 식별번호. 정책이면 고정값이다
 */
public record SyncBlockedCopyCommand(Kind kind, String id) {

    /** 원본에서 찾는 방법 */
    public enum Kind {
        /** 자전거 */
        BIKE,
        /** 대여소 */
        STATION,
        /** 사본에 없는 비콘이 설치된 대여소 */
        BEACON,
        /** 자기 지자체의 운영 정책 */
        POLICY
    }

    public static SyncBlockedCopyCommand bike(String bikeNo) {
        return new SyncBlockedCopyCommand(Kind.BIKE, bikeNo);
    }

    public static SyncBlockedCopyCommand station(String stationId) {
        return new SyncBlockedCopyCommand(Kind.STATION, stationId);
    }

    public static SyncBlockedCopyCommand beacon(String beaconId) {
        return new SyncBlockedCopyCommand(Kind.BEACON, beaconId);
    }

    public static SyncBlockedCopyCommand policy() {
        return new SyncBlockedCopyCommand(Kind.POLICY, "POLICY");
    }
}
