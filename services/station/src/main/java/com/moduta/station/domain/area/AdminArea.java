package com.moduta.station.domain.area;

/** F-STN-11 사본 대조용 조회. 관할표 키는 앞자리 0을 포함하는 5자리와 10자리 문자열이다. */
public record AdminArea(
        String districtCode, String adminDongCode, String districtName, String adminDongName, boolean active) {
    public String key() {
        return districtCode + adminDongCode;
    }
}
