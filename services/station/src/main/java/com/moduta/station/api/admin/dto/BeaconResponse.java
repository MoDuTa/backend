package com.moduta.station.api.admin.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.Builder;
import lombok.Value;
import org.jspecify.annotations.Nullable;

/** API-STN-08~10. 점검 근거 원문과 처리자·메모는 내보내지 않는다. */
public final class BeaconResponse {
    private BeaconResponse() {}

    @Value
    @Builder
    public static class Device {
        String beaconId;
        OffsetDateTime installedAt;
    }

    @Value
    @Builder
    public static class Inspection {
        String inspectionId;
        LocalDate inspectionDate;
        String issueType;
        int caseCount;
        String evidenceSummary;
        OffsetDateTime receivedAt;
        String status;
    }

    @Value
    @Builder
    public static class Result {
        String inspectionId;
        String status;

        @Nullable
        String resolution;

        @Nullable
        OffsetDateTime closedAt;
    }

    @Value
    @Builder
    public static class Item {
        String stationId;
        String stationName;
        BigDecimal latitude;
        BigDecimal longitude;
        List<Device> beacons;
        List<Inspection> openInspections;
    }

    @Value
    @Builder
    public static class Detail {
        String stationId;
        String stationName;
        BigDecimal latitude;
        BigDecimal longitude;
        List<Device> beacons;
        List<Inspection> openInspections;

        @Nullable
        Result selectedInspection;
    }
}
