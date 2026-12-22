package com.moduta.station.application.station.dto;

import java.math.BigDecimal;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ChangeStationCommand {
    private final @Nullable String stationName;
    private final @Nullable String address;
    private final @Nullable BigDecimal latitude;
    private final @Nullable BigDecimal longitude;
    private final @Nullable String districtCode;
    private final @Nullable String adminDongCode;
    private final @Nullable Integer rackCount;
    private final @Nullable String operatingHours;
    private final @Nullable String closedDays;
    private final @Nullable Long expectedStationVersion;
    private final @Nullable String reason;
    private final @Nullable String status;
    private final @Nullable Boolean confirmedSameSite;
    private final @Nullable Boolean emergencyPause;
    private final boolean hoursProvided;
    private final boolean daysProvided;
}
