package com.moduta.prediction.application.export;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.event.testing.OutboxEvents.Saved;
import com.moduta.prediction.PredictionTestConfig.Rows;
import com.moduta.prediction.application.port.ExportStoragePort;
import com.moduta.prediction.application.port.FieldOpsPort;
import com.moduta.prediction.application.port.StationNumberPort;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import org.springframework.boot.test.context.TestComponent;

/** 내보내기 시험의 자료와 가짜 보관처. 보관처는 받은 파일의 내용을 이름과 함께 기억한다. */
@TestComponent
class ExportScenario {

    /** 올린 순서대로의 파일 이름과 내용 */
    record Upload(String objectKey, String content, Path path) {}

    private final MovableClock clock;
    private final Rows rows;
    final List<Upload> uploads = Collections.synchronizedList(new ArrayList<>());

    /** 올리려고 한 이름. 실패한 것도 들어 있다 */
    final List<String> attempts = Collections.synchronizedList(new ArrayList<>());

    /** 참이면 그 이름의 파일을 올리지 못한다 */
    volatile Predicate<String> isBroken = key -> false;

    ExportScenario(MovableClock clock, Rows rows) {
        this.clock = clock;
        this.rows = rows;
    }

    /** 가짜 상대를 정상으로 두고 시각을 12월 29일 03:00으로 옮긴다. 예측 오차 자료는 12월 27일 치까지 날마다 올린 상태다. */
    void reset(ExportStoragePort storage, FieldOpsPort fieldOps, StationNumberPort numbers) {
        uploads.clear();
        attempts.clear();
        isBroken = key -> false;
        doAnswer(call -> {
                    String key = call.getArgument(0);
                    Path path = call.getArgument(1);
                    attempts.add(key);
                    if (isBroken.test(key)) {
                        throw new IllegalStateException("올릴 수 없음: " + key);
                    }
                    uploads.add(new Upload(key, Files.readString(path), path));
                    return null;
                })
                .when(storage)
                .upload(anyString(), any());
        when(fieldOps.getCenters()).thenReturn(List.of());
        when(numbers.getNumbers()).thenReturn(Map.of());
        at("2026-12-29T03:00:00+09:00");
        for (int day = 22; day <= 27; day++) {
            run("FORECAST_ERROR", "2026-12-" + day, "SUCCEEDED");
        }
    }

    void at(String time) {
        clock.moveTo(OffsetDateTime.parse(time).toZonedDateTime());
    }

    /** 사본이 마지막으로 바뀐 시각은 12월 1일이다. */
    void station(String stationId, String name, String status) {
        rows.run("INSERT INTO station_copy (station_id, station_name, changed_at, latitude, longitude, rack_count,"
                + " status, station_version, updated_at) VALUES ('" + stationId + "', '" + name
                + "', '2026-11-30T09:00:00.123456+09:00', 37.55495, 126.910835, 14, '" + status
                + "', 1, '2026-12-01T00:00:00+09:00')");
    }

    /** 그날 실행하지 못한 것으로 만든다. */
    void forget(String type, String date) {
        rows.run("DELETE FROM export_run WHERE export_type = '" + type + "' AND target_date = '" + date + "'");
    }

    void run(String type, String date, String status) {
        forget(type, date);
        boolean isUploaded = status.equals("SUCCEEDED");
        rows.run("INSERT INTO export_run (export_type, target_date, status, started_at, finished_at, row_count,"
                + " object_key) VALUES ('" + type + "', '" + date + "', '" + status + "', '" + date
                + "T03:00:00+09:00', " + (status.equals("RUNNING") ? "NULL" : "'" + date + "T03:01:00+09:00'") + ", "
                + (isUploaded ? "1, 'k'" : "NULL, NULL") + ")");
    }

    /** 미리 넣어 둔 성공 기록은 뺀다. */
    List<String> runs() {
        return rows.texts("""
                SELECT export_type || ' ' || to_char(target_date, 'MM-DD') || ' ' || status || ' ' || attempt_count
                       || coalesce(' ' || row_count || ' ' || object_key, '')
                FROM export_run WHERE object_key IS DISTINCT FROM 'k' ORDER BY export_type, target_date
                """);
    }

    List<String> keys() {
        return uploads.stream().map(Upload::objectKey).toList();
    }

    String content(String objectKey) {
        return uploads.stream()
                .filter(upload -> upload.objectKey().equals(objectKey))
                .findFirst()
                .orElseThrow()
                .content();
    }

    List<Saved> alerts() {
        return OutboxEvents.ofType(rows.jdbc(), "EV-COM-01");
    }

    List<String> alertIds() {
        return alerts().stream()
                .map(alert -> alert.payload().get("businessId").asString())
                .toList();
    }
}
