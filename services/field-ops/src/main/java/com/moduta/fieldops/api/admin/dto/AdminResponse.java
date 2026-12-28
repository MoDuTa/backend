package com.moduta.fieldops.api.admin.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** F-FOP-01·02·04 센터·기사·재배치 출발 시간 관리 응답. */
public final class AdminResponse {
    private AdminResponse() {}

    @lombok.Builder
    public record Summary(
            String centerId,
            String centerName,
            String address,
            BigDecimal latitude,
            BigDecimal longitude,
            String useStatus,
            int regionCount,
            int stationCount,
            int driverCount,
            int workingDriverCount,
            int loadCapacity,
            int normalLoad,
            int brokenLoad) {}

    @lombok.Builder
    public record Region(String regionLevel, String regionCode, String districtCode) {}

    @lombok.Builder
    public record Station(String stationId, String status, boolean isTransferPending) {}

    @lombok.Builder
    public record Member(String driverId, String driverName, boolean isWorking, int normalLoad, int brokenLoad) {}

    @lombok.Builder
    public record Detail(
            String centerId,
            String centerName,
            String address,
            BigDecimal latitude,
            BigDecimal longitude,
            String useStatus,
            List<Region> regions,
            List<Station> stations,
            List<Member> drivers) {}

    @lombok.Builder
    public record Area(
            String districtCode,
            String districtName,
            String adminDongCode,
            String adminDongName,
            boolean isActive,
            @Nullable String assignedCenterId,
            @Nullable String assignedLevel) {}

    @lombok.Builder
    public record Saved(
            String centerId,
            List<Region> regions,
            int stationCount,
            List<String> transferPendingStationIds,
            int releasedVisitCount) {}

    @lombok.Builder
    public record Driver(
            String driverId,
            String driverName,
            String accountStatus,
            @Nullable String centerId,
            String lockStatus,
            boolean isWorking,
            int normalLoad,
            int brokenLoad,
            int extraCapacity) {}

    @lombok.Builder
    public record Assigned(String driverId, String centerId) {}

    @lombok.Builder
    public record DepartureTimes(
            List<String> departureTimes,
            boolean isConfigured,
            @Nullable String updatedBy,
            @Nullable OffsetDateTime updatedAt) {}
}
