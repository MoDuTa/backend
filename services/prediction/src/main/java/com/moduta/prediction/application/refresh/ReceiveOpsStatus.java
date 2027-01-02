package com.moduta.prediction.application.refresh;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.prediction.application.port.FieldOpsPort;
import com.moduta.prediction.domain.ops.OpsCenter;
import com.moduta.prediction.domain.ops.OpsCenterReport;
import com.moduta.prediction.domain.ops.OpsReport;
import com.moduta.prediction.domain.ops.OpsSnapshotRepository;
import com.moduta.prediction.domain.ops.ReceivedOps;
import com.moduta.prediction.domain.refresh.RefreshTiming;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * field-ops의 운행 현황을 받아 저장하고 대여소의 담당 센터를 맞춘다(F-PRD-05 2단계).
 *
 * <p>담당 센터는 예측 API를 부르기 전에 커밋해 이 회차가 실패해도 남긴다(D-PRD-33).
 */
@Slf4j
@Component
@RequiredArgsConstructor
class ReceiveOpsStatus {

    private final RefreshTiming timing;
    private final FieldOpsPort fieldOps;
    private final OpsSnapshotRepository snapshots;
    private final AlignStationCenters alignStationCenters;
    private final DeploymentNames names;
    private final TransactionTemplate transaction;
    private final DatabaseTime databaseTime;

    /** 받지 못했으면 모든 센터가 '현황 없음'이다. 회차는 계속한다. */
    ReceivedOps execute(OffsetDateTime baseAt) {
        List<@Nullable OpsCenterReport> reports;
        try {
            reports = fieldOps.getCenters();
        } catch (RuntimeException e) {
            log.warn("운행 현황을 받지 못해 모든 센터를 '현황 없음'으로 둡니다: {}", baseAt, e);
            return ReceivedOps.none();
        }
        OffsetDateTime receivedAt = databaseTime.now().atOffset(ZoneOffset.UTC);
        OpsReport report = OpsReport.of(names.tenantId().orElseThrow().value(), reports);
        if (!report.rejections().isEmpty()) {
            log.warn("값이 잘못된 센터를 '현황 없음'으로 둡니다: {} {}", baseAt, report.rejections());
        }

        Map<String, OpsCenter> valid = new HashMap<>();
        Set<String> stale = new HashSet<>();
        transaction.executeWithoutResult(status -> {
            for (OpsCenter center : report.centers()) {
                boolean isStale = timing.isStaleOps(baseAt, center.statusAt(), receivedAt);
                snapshots.save(baseAt, center, receivedAt, isStale);
                if (isStale) {
                    stale.add(center.centerId());
                } else {
                    valid.put(center.centerId(), center);
                }
            }
            alignStationCenters.align(report);
        });
        return new ReceivedOps(receivedAt, valid, stale);
    }
}
