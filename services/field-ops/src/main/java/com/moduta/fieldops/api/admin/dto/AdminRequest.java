package com.moduta.fieldops.api.admin.dto;

import java.util.List;
import org.jspecify.annotations.Nullable;

/** F-FOP-01·02 권역 전체 교체와 기사 센터 지정 요청. */
public final class AdminRequest {
    private AdminRequest() {}

    public record Region(
            @Nullable String regionLevel, @Nullable String regionCode) {}

    public record Replace(@Nullable List<Region> regions) {}

    public record Assign(@Nullable String centerId) {}
}
