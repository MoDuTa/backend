package com.moduta.fieldops.domain.copy;

/** F-FOP-11 버전 대조에 사용하는 사본 원본별 키. */
public enum CopyTarget {
    CENTER("centerId", "centerVersion", "select center_id,center_version from center_copy where center_id in (:ids)"),
    DRIVER("driverId", "accountVersion", "select driver_id,account_version from driver where driver_id in (:ids)"),
    STATION(
            "stationId",
            "stationVersion",
            "select station_id,station_version from station_copy where station_id in (:ids)");
    public final String key;
    public final String version;
    public final String query;

    CopyTarget(String key, String version, String query) {
        this.key = key;
        this.version = version;
        this.query = query;
    }
}
