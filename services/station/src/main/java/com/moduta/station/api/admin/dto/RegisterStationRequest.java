package com.moduta.station.api.admin.dto;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import java.math.BigDecimal;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** F-STN-03 관리자가 직접 등록하는 대여소 정보. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RegisterStationRequest {
    @JsonSetter(nulls = Nulls.FAIL)
    private @Nullable String stationName;

    @JsonSetter(nulls = Nulls.FAIL)
    private @Nullable String address;

    @JsonSetter(nulls = Nulls.FAIL)
    private @Nullable BigDecimal latitude;

    @JsonSetter(nulls = Nulls.FAIL)
    private @Nullable BigDecimal longitude;

    @JsonSetter(nulls = Nulls.FAIL)
    private @Nullable String districtCode;

    @JsonSetter(nulls = Nulls.FAIL)
    private @Nullable String adminDongCode;

    @JsonSetter(nulls = Nulls.FAIL)
    private @Nullable Integer rackCount;

    private @Nullable String operatingHours;
    private @Nullable String closedDays;
}
