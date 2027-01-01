package com.moduta.prediction.domain.ops;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * 한 번 받은 운행 현황. 규칙에 어긋난 센터만 빼고 나머지를 쓴다(F-PRD-05 2단계).
 *
 * @param centers 값이 맞는 센터
 * @param rejections 뺀 센터의 까닭. 로그에 남긴다
 */
public record OpsReport(List<OpsCenter> centers, List<String> rejections) {

    public static OpsReport of(String tenantId, List<? extends @Nullable OpsCenterReport> reports) {
        Map<String, Integer> centerCounts = new HashMap<>();
        Map<String, Set<Integer>> centersByStation = new HashMap<>();
        for (int index = 0; index < reports.size(); index++) {
            OpsCenterReport report = reports.get(index);
            if (report == null) {
                continue;
            }
            if (report.centerId() != null) {
                centerCounts.merge(report.centerId(), 1, Integer::sum);
            }
            for (String stationId : stationIds(report)) {
                centersByStation
                        .computeIfAbsent(stationId, key -> new HashSet<>())
                        .add(index);
            }
        }

        List<OpsCenter> centers = new ArrayList<>();
        List<String> rejections = new ArrayList<>();
        for (OpsCenterReport report : reports) {
            try {
                if (report == null) {
                    throw new IllegalArgumentException("빈 센터가 왔습니다");
                }
                OpsCenter center = OpsCenter.from(tenantId, report);
                if (centerCounts.getOrDefault(center.centerId(), 0) > 1) {
                    throw new IllegalArgumentException("같은 센터가 두 번 있습니다");
                }
                for (OpsCenter.OpsStation station : center.stations()) {
                    if (centersByStation
                                    .getOrDefault(station.stationId(), Set.of())
                                    .size()
                            > 1) {
                        throw new IllegalArgumentException("다른 센터의 목록에도 있는 대여소입니다: " + station.stationId());
                    }
                }
                centers.add(center);
            } catch (IllegalArgumentException e) {
                rejections.add("%s: %s".formatted(report == null ? null : report.centerId(), e.getMessage()));
            }
        }
        return new OpsReport(List.copyOf(centers), List.copyOf(rejections));
    }

    private static List<String> stationIds(OpsCenterReport report) {
        if (report.stations() == null) {
            return List.of();
        }
        return report.stations().stream()
                .filter(Objects::nonNull)
                .map(OpsCenterReport.Station::stationId)
                .filter(Objects::nonNull)
                .toList();
    }
}
