package com.moduta.station.domain.station;

import java.util.regex.Pattern;

/** F-STN-02 관리자 대여소 조회와 정보·운영 상태 변경. 지점 번호의 소속과 소문자 UUIDv7 형식을 확인한다. */
public final class StationIds {
    private static final Pattern UUID_V7 =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");

    private StationIds() {}

    public static boolean isLocal(String stationId, String tenantId) {
        return tenantId.matches("[0-9]{3}")
                && stationId.startsWith(tenantId + "-")
                && isRequestKey(stationId.substring(4));
    }

    public static boolean isRequestKey(String key) {
        return UUID_V7.matcher(key).matches();
    }
}
