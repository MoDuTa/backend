package com.moduta.fieldops.application.admin.dto;

import com.moduta.fieldops.domain.area.AreaTable.Region;
import java.math.BigDecimal;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** F-FOP-01·02 센터·기사 관리 조회 및 저장 결과. */
public final class AdminResult {
    private AdminResult() {}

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

    public record Station(String stationId, String status, boolean isTransferPending) {}

    public record Member(String driverId, String driverName, boolean isWorking, int normalLoad, int brokenLoad) {}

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

    public record Area(
            String districtCode,
            String districtName,
            String adminDongCode,
            String adminDongName,
            boolean isActive,
            @Nullable String assignedCenterId,
            @Nullable String assignedLevel) {}

    public record Saved(
            String centerId,
            List<Region> regions,
            int stationCount,
            List<String> transferPendingStationIds,
            int releasedVisitCount) {}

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

    public record Assigned(String driverId, String centerId) {}
}
