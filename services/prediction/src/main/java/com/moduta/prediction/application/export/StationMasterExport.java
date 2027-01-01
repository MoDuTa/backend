package com.moduta.prediction.application.export;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.prediction.application.port.ExportStoragePort;
import com.moduta.prediction.application.port.FieldOpsPort;
import com.moduta.prediction.application.port.StationNumberPort;
import com.moduta.prediction.application.refresh.AlignStationCenters;
import com.moduta.prediction.domain.copy.StationCopyRepository;
import com.moduta.prediction.domain.copy.StationMasterRow;
import com.moduta.prediction.domain.export.ExportOutcome;
import com.moduta.prediction.domain.export.ExportRunRepository;
import com.moduta.prediction.domain.export.ExportSchedule;
import com.moduta.prediction.domain.export.ExportType;
import com.moduta.prediction.domain.ops.OpsCenterReport;
import com.moduta.prediction.domain.ops.OpsReport;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** 대여소 기준정보 파일. 담당 센터와 공개 자료 번호를 맞춘 뒤 사본이 바뀌었으면 전부 올린다(F-PRD-08 3단계). */
@Slf4j
@Component
@RequiredArgsConstructor
class StationMasterExport {

    private final ExportSchedule schedule;
    private final FieldOpsPort fieldOps;
    private final StationNumberPort stationNumbers;
    private final AlignStationCenters alignStationCenters;
    private final StationCopyRepository stations;
    private final ExportRunRepository runs;
    private final ExportStoragePort storage;
    private final DeploymentNames names;
    private final TransactionTemplate transaction;
    private final DatabaseTime databaseTime;

    ExportOutcome export(LocalDate today) {
        alignCenters();
        alignNumbers();
        if (!isChanged()) {
            return ExportOutcome.noChange();
        }
        List<StationMasterRow> rows = stations.findMasterRows();
        try (CsvFile file = CsvFile.create(StationMasterRow.HEADER)) {
            rows.forEach(row -> file.add(row.toCsv()));
            Path path = file.complete();
            if (schedule.isUploadClosed(today, databaseTime.now().atOffset(ZoneOffset.UTC))) {
                log.warn("올리기 마감이 지나 대여소 기준정보 파일을 올리지 않습니다. 다음 날 파일에 담습니다: {}", today);
                return ExportOutcome.failed();
            }
            String objectKey = ExportType.STATION_MASTER.objectKey(tenantId(), today);
            storage.upload(objectKey, path);
            return ExportOutcome.uploaded(file.rowCount(), objectKey);
        }
    }

    /** 현황은 저장하지 않고 담당 센터만 맞춘다. 받지 못하면 마지막 값을 쓴다(E3). */
    private void alignCenters() {
        List<@Nullable OpsCenterReport> reports;
        try {
            reports = fieldOps.getCenters();
        } catch (RuntimeException e) {
            log.warn("운행 현황을 받지 못해 담당 센터를 마지막 값으로 둡니다", e);
            return;
        }
        OpsReport report = OpsReport.of(tenantId(), reports);
        if (!report.rejections().isEmpty()) {
            log.warn("값이 잘못된 센터의 담당 대여소는 맞추지 않습니다: {}", report.rejections());
        }
        transaction.executeWithoutResult(status -> alignStationCenters.align(report));
    }

    /** 응답이 하나라도 잘못됐으면 아무 번호도 고치지 않는다(E3). 빈 목록은 정상이라 모두 비운다. */
    private void alignNumbers() {
        Map<String, String> numbers;
        try {
            numbers = stationNumbers.getNumbers();
        } catch (RuntimeException e) {
            log.warn("대여소 공개 자료 번호를 받지 못했거나 응답이 잘못돼 마지막 값으로 둡니다", e);
            return;
        }
        int changed = stations.updateStationNos(numbers);
        if (changed > 0) {
            log.info("대여소 공개 자료 번호를 맞췄습니다: {}", changed);
        }
    }

    private boolean isChanged() {
        return runs.findLastUploadStartedAt(ExportType.STATION_MASTER)
                .map(startedAt -> stations.existsUpdatedAfter(schedule.changedSince(startedAt)))
                .orElseGet(stations::existsAny);
    }

    private String tenantId() {
        return names.tenantId().orElseThrow().value();
    }
}
