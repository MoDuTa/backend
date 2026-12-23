package com.moduta.station.application.area.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-STN-11 사본 대조용 조회. 관할 코드와 현재 명칭. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListAdminAreasResult {
    private final String districtCode;
    private final String adminDongCode;
    private final String districtName;
    private final String adminDongName;
    private final boolean active;
}
