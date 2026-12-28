package com.moduta.fieldops.api.admin.dto;

import java.util.List;
import org.jspecify.annotations.Nullable;

/** F-FOP-01·02·04 권역 전체 교체, 기사 센터 지정, 재배치 출발 시간 저장 요청. */
public final class AdminRequest {
    private AdminRequest() {}

    public record Region(
            @Nullable String regionLevel, @Nullable String regionCode) {}

    public record Replace(@Nullable List<Region> regions) {}

    public record Assign(@Nullable String centerId) {}

    public record DepartureTimes(@Nullable List<@Nullable String> departureTimes) {}
}
