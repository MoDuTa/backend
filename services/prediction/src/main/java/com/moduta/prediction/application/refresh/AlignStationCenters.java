package com.moduta.prediction.application.refresh;

import com.moduta.prediction.domain.copy.StationCopyRepository;
import com.moduta.prediction.domain.copy.TargetStation;
import com.moduta.prediction.domain.ops.OpsCenter;
import com.moduta.prediction.domain.ops.OpsReport;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** 센터별 담당 대여소 목록으로 대여소 사본의 담당 센터를 맞춘다(D-PRD-33). 현황이 유효 시간 밖이어도 담당은 맞춘다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class AlignStationCenters {

    private final StationCopyRepository stations;

    /** 값을 바꿀 대여소만 고친다. 트랜잭션 안에서 부른다. */
    public void align(OpsReport report) {
        Map<String, String> centerIdByStation = new HashMap<>();
        for (OpsCenter center : report.centers()) {
            center.stations().forEach(station -> centerIdByStation.put(station.stationId(), center.centerId()));
        }
        if (centerIdByStation.isEmpty()) {
            return;
        }
        boolean isComplete = isComplete(report);
        int updated = stations.updateCenters(centerIdByStation);
        int cleared = isComplete ? stations.clearCentersExcept(centerIdByStation.keySet()) : 0;
        if (updated + cleared > 0) {
            log.info("대여소의 담당 센터를 맞췄습니다. 바꿈 {}, 비움 {}", updated, cleared);
        }
    }

    /** 일부만 온 응답을 '담당이 없어졌다'로 읽지 않는다. 지금 담당 센터가 모두 왔고 잘못된 센터가 없을 때만 비운다. */
    private boolean isComplete(OpsReport report) {
        List<TargetStation> targets = stations.findTargets();
        Set<String> currentIds = targets.stream()
                .map(TargetStation::centerId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Set<String> receivedIds =
                report.centers().stream().map(OpsCenter::centerId).collect(Collectors.toSet());
        return report.rejections().isEmpty() && receivedIds.containsAll(currentIds);
    }
}
