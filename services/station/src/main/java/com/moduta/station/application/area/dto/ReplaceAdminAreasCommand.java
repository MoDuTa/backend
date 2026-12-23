package com.moduta.station.application.area.dto;

import com.moduta.station.domain.area.AdminArea;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-STN-11 관할표 갱신. 승인 원본의 지역과 전체 건수를 확인한 뒤 전달한다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ReplaceAdminAreasCommand {
    private final String tenantId;
    private final int expectedCount;
    private final List<AdminArea> rows;
}
