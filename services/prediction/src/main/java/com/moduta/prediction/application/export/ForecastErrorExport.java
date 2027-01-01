package com.moduta.prediction.application.export;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.prediction.application.port.ExportStoragePort;
import com.moduta.prediction.domain.export.ExportOutcome;
import com.moduta.prediction.domain.export.ExportSchedule;
import com.moduta.prediction.domain.export.ExportType;
import com.moduta.prediction.domain.forecast.ForecastErrorRow;
import com.moduta.prediction.domain.forecast.ForecastRepository;
import java.time.LocalDate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 예측 오차 자료. 하루 치 예측값 전부에 실제 값을 이어 올린다(F-PRD-08 2단계). */
@Component
class ForecastErrorExport {

    /** DB가 정렬을 마치고 첫 줄을 줄 때까지의 제한이다. 드라이버는 그 뒤에 나눠 읽는 동안에는 시간을 재지 않는다 */
    private static final int READ_TIMEOUT_SECONDS = 600;

    private final ExportSchedule schedule;
    private final ForecastRepository forecasts;
    private final ExportStoragePort storage;
    private final DeploymentNames names;
    private final TransactionTemplate reading;

    ForecastErrorExport(
            ExportSchedule schedule,
            ForecastRepository forecasts,
            ExportStoragePort storage,
            DeploymentNames names,
            PlatformTransactionManager transactions) {
        this.schedule = schedule;
        this.forecasts = forecasts;
        this.storage = storage;
        this.names = names;
        this.reading = new TransactionTemplate(transactions);
        reading.setReadOnly(true);
        reading.setTimeout(READ_TIMEOUT_SECONDS);
    }

    /** 예측값이 하나도 없으면 머리줄만 올린다(E2). 올리는 동안에는 DB 연결을 잡지 않는다. */
    ExportOutcome export(LocalDate targetDate) {
        String tenantId = names.tenantId().orElseThrow().value();
        try (CsvFile file = CsvFile.create(ForecastErrorRow.HEADER)) {
            reading.executeWithoutResult(status -> forecasts.readWithErrors(
                    schedule.startOf(targetDate),
                    schedule.startOf(targetDate.plusDays(1)),
                    row -> file.add(row.toCsv(tenantId))));
            String objectKey = ExportType.FORECAST_ERROR.objectKey(tenantId, targetDate);
            storage.upload(objectKey, file.complete());
            return ExportOutcome.uploaded(file.rowCount(), objectKey);
        }
    }
}
