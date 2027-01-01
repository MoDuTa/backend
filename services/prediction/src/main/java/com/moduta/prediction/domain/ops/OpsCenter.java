package com.moduta.prediction.domain.ops;

import com.moduta.prediction.domain.copy.LocalIds;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** 값을 확인한 센터의 운행 현황(ERD 3.11·3.12). */
public record OpsCenter(
        String centerId,
        OffsetDateTime statusAt,
        long fieldopsPlanVersion,
        int activeVehicleCount,
        int manualRecoveryVehicleCount,
        int normalLoad,
        int brokenLoad,
        int freeCapacity,
        List<OpsStation> stations) {

    /** 담당 대여소의 남은 작업 */
    public record OpsStation(
            String stationId,
            int pendingDeployQty,
            int pendingCollectQty,
            boolean isWorking,
            boolean isArrivalProtected,
            @Nullable OffsetDateTime nextArrivalAt) {}

    /** 고른 대여소의 작업만 남긴 현황 */
    public OpsCenter withStations(Set<String> stationIds) {
        return new OpsCenter(
                centerId,
                statusAt,
                fieldopsPlanVersion,
                activeVehicleCount,
                manualRecoveryVehicleCount,
                normalLoad,
                brokenLoad,
                freeCapacity,
                stations.stream()
                        .filter(station -> stationIds.contains(station.stationId()))
                        .toList());
    }

    /**
     * 계약에 맞는지 확인한다. 남은 적재 공간은 수동 회수로 실을 대수를 뺀 값이라 음수일 수 있다.
     *
     * @throws IllegalArgumentException 비었거나 규칙에 어긋난 값이 있을 때. 0으로 바꿔 쓰지 않는다
     */
    static OpsCenter from(String tenantId, OpsCenterReport report) {
        String centerId = LocalIds.require(report.centerId());
        int activeVehicleCount = requireCount(report.activeVehicleCount(), "업무 중 차량 수");
        int manualRecoveryVehicleCount = requireCount(report.manualRecoveryVehicleCount(), "수동 회수 중 차량 수");
        if (manualRecoveryVehicleCount > activeVehicleCount) {
            throw new IllegalArgumentException("수동 회수 중 차량이 업무 중 차량보다 많습니다");
        }
        long planVersion = require(report.fieldopsPlanVersion(), "계획 버전");
        if (planVersion < 0) {
            throw new IllegalArgumentException("계획 버전이 음수입니다");
        }
        List<OpsStation> stations = new ArrayList<>();
        Set<String> stationIds = new HashSet<>();
        for (OpsCenterReport.@Nullable Station row : require(report.stations(), "대여소 목록")) {
            OpsStation station = station(tenantId, require(row, "대여소"));
            if (!stationIds.add(station.stationId())) {
                throw new IllegalArgumentException("같은 대여소가 두 번 있습니다: " + station.stationId());
            }
            stations.add(station);
        }
        return new OpsCenter(
                centerId,
                micros(require(report.statusAt(), "현황 시각")),
                planVersion,
                activeVehicleCount,
                manualRecoveryVehicleCount,
                requireCount(report.normalLoad(), "정상 적재량"),
                requireCount(report.brokenLoad(), "고장 적재량"),
                require(report.freeCapacity(), "남은 적재 공간"),
                List.copyOf(stations));
    }

    private static OpsStation station(String tenantId, OpsCenterReport.Station row) {
        OffsetDateTime nextArrivalAt = row.nextArrivalAt();
        return new OpsStation(
                LocalIds.requireStation(tenantId, row.stationId()),
                requireCount(row.pendingDeployQty(), "미완료 배치"),
                requireCount(row.pendingCollectQty(), "미완료 수거"),
                require(row.isWorking(), "작업 중 여부"),
                require(row.isArrivalProtected(), "도착 임박 보호 여부"),
                nextArrivalAt == null ? null : micros(nextArrivalAt));
    }

    /** DB에 남는 값과 AI에 보내는 값을 같게 한다. */
    private static OffsetDateTime micros(OffsetDateTime time) {
        return time.truncatedTo(ChronoUnit.MICROS);
    }

    private static int requireCount(@Nullable Integer value, String name) {
        int count = require(value, name);
        if (count < 0) {
            throw new IllegalArgumentException(name + "이(가) 음수입니다");
        }
        return count;
    }

    private static <T> T require(@Nullable T value, String name) {
        if (value == null) {
            throw new IllegalArgumentException(name + "이(가) 비었습니다");
        }
        return value;
    }
}
