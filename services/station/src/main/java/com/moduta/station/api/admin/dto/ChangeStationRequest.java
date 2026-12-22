package com.moduta.station.api.admin.dto;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import java.math.BigDecimal;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** F-STN-02 대여소 정보·상태 변경. 운영시간과 휴무의 미입력과 명시적 삭제를 구분한다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ChangeStationRequest {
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

    @JsonSetter(nulls = Nulls.FAIL)
    private @Nullable Long expectedStationVersion;

    @JsonSetter(nulls = Nulls.FAIL)
    private @Nullable String reason;

    @JsonSetter(nulls = Nulls.FAIL)
    private @Nullable String status;

    @JsonSetter(nulls = Nulls.FAIL)
    private @Nullable Boolean confirmedSameSite;

    @JsonSetter(nulls = Nulls.FAIL)
    private @Nullable Boolean emergencyPause;

    @Getter(AccessLevel.NONE)
    private boolean hoursProvided;

    @Getter(AccessLevel.NONE)
    private boolean daysProvided;

    @JsonSetter("operatingHours")
    private void readOperatingHours(@Nullable String value) {
        operatingHours = value;
        hoursProvided = true;
    }

    @JsonSetter("closedDays")
    private void readClosedDays(@Nullable String value) {
        closedDays = value;
        daysProvided = true;
    }

    public boolean hasOperatingHoursValue() {
        return hoursProvided;
    }

    public boolean hasClosedDaysValue() {
        return daysProvided;
    }
}
