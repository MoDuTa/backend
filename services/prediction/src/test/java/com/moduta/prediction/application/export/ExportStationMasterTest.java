package com.moduta.prediction.application.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.moduta.prediction.PredictionTest;
import com.moduta.prediction.PredictionTestConfig.Rows;
import com.moduta.prediction.RefreshScenario;
import com.moduta.prediction.application.port.ExportStoragePort;
import com.moduta.prediction.application.port.FieldOpsPort;
import com.moduta.prediction.application.port.StationNumberPort;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

/** F-PRD-08 3단계: 대여소 기준정보 파일 */
@PredictionTest
@Import(ExportScenario.class)
class ExportStationMasterTest {

    private static final String KEY = "stations/001/2026-12-29.csv";
    private static final String HEADER =
            "stationId,stationName,latitude,longitude,capacity,operating,changedAt,centerId,stationNo\n";

    @Autowired
    ExportScenario scenario;

    @Autowired
    ExportAiFiles exportAiFiles;

    @Autowired
    FieldOpsPort fieldOps;

    @Autowired
    StationNumberPort stationNumbers;

    @Autowired
    Rows rows;

    @BeforeEach
    void reset(@Autowired ExportStoragePort storage) {
        scenario.reset(storage, fieldOps, stationNumbers);
    }

    private void centers(String centerId, String... stationIds) {
        when(fieldOps.getCenters())
                .thenReturn(List.of(RefreshScenario.center(
                        centerId, OffsetDateTime.parse("2026-12-29T02:59:00+09:00"), stationIds)));
    }

    private List<String> copies() {
        return rows.texts("""
                SELECT station_id || ' ' || coalesce(center_id, '-') || ' ' || coalesce(station_no, '-')
                FROM station_copy ORDER BY station_id
                """);
    }

    private String status() {
        return rows.texts("SELECT status FROM export_run WHERE export_type = 'STATION_MASTER'"
                        + " ORDER BY target_date DESC LIMIT 1")
                .getFirst();
    }

    @Test
    @DisplayName("F-PRD-08 3·4단계 담당 센터와 공개 자료 번호를 맞춘 뒤 폐쇄한 곳까지 사본 전부를 번호순으로 올린다")
    void uploadsAllCopies() {
        scenario.station("001-S3", "닫힌 대여소", "CLOSED");
        scenario.station("001-S1", "망원역 1번출구 앞", "OPERATING");
        scenario.station("001-S2", "서울, \"중앙\" 광장", "PAUSED");
        centers("C1", "001-S1");
        when(stationNumbers.getNumbers()).thenReturn(Map.of("001-S1", "102", "001-S9", "999"));

        exportAiFiles.execute();

        assertThat(scenario.content(KEY)).isEqualTo(HEADER + """
                001-S1,망원역 1번출구 앞,37.5549500,126.9108350,14,true,2026-11-30T09:00:00+09:00,C1,102
                001-S2,"서울, ""중앙"" 광장",37.5549500,126.9108350,14,false,2026-11-30T09:00:00+09:00,,
                001-S3,닫힌 대여소,37.5549500,126.9108350,14,false,2026-11-30T09:00:00+09:00,,
                """);
        assertThat(scenario.runs()).contains("STATION_MASTER 12-29 SUCCEEDED 1 3 " + KEY);
        assertThat(scenario.uploads)
                .allSatisfy(upload -> assertThat(upload.path()).doesNotExist());
        assertThat(rows.count("ops_snapshot")).isZero();
    }

    @Test
    @DisplayName("F-PRD-08 3단계 마지막으로 올린 뒤 바뀐 대여소가 없거나 사본이 비었으면 올리지 않고 '변경 없음'으로 남긴다")
    void skipsUnchanged() {
        exportAiFiles.execute();
        assertThat(status()).isEqualTo("NO_CHANGE");

        scenario.station("001-S1", "가", "OPERATING");
        scenario.at("2026-12-30T03:00:00+09:00");
        exportAiFiles.execute();
        assertThat(status()).isEqualTo("SUCCEEDED");

        scenario.at("2026-12-31T03:00:00+09:00");
        exportAiFiles.execute();
        assertThat(status()).isEqualTo("NO_CHANGE");
        assertThat(scenario.keys())
                .filteredOn(key -> key.startsWith("stations/"))
                .containsExactly("stations/001/2026-12-30.csv");
    }

    @Test
    @DisplayName("F-PRD-08 3단계 마지막으로 올린 실행이 시작하기 10분 전부터 바뀐 사본이 있으면 다시 올린다")
    void uploadsLateCommit() {
        scenario.run("STATION_MASTER", "2026-12-28", "SUCCEEDED");
        scenario.station("001-S1", "가", "OPERATING");
        rows.run("UPDATE station_copy SET updated_at = '2026-12-28T02:50:00+09:00'");
        exportAiFiles.execute();
        assertThat(status()).isEqualTo("NO_CHANGE");

        rows.run("DELETE FROM export_run WHERE target_date = '2026-12-29'");
        rows.run("UPDATE station_copy SET updated_at = '2026-12-28T02:50:01+09:00'");
        exportAiFiles.execute();
        assertThat(status()).isEqualTo("SUCCEEDED");
    }

    @Test
    @DisplayName("F-PRD-08 3단계 담당 센터나 공개 자료 번호만 바뀐 날도 올리고, 같은 값을 받으면 바뀐 것으로 보지 않는다")
    void uploadsWhenOnlyNumberChanged() {
        scenario.run("STATION_MASTER", "2026-12-28", "SUCCEEDED");
        scenario.station("001-S1", "가", "OPERATING");
        rows.run("UPDATE station_copy SET center_id = 'C1', station_no = '102',"
                + " updated_at = '2026-12-02T00:00:00+09:00'");
        centers("C1", "001-S1");
        when(stationNumbers.getNumbers()).thenReturn(Map.of("001-S1", "102"));
        exportAiFiles.execute();
        assertThat(status()).isEqualTo("NO_CHANGE");

        rows.run("DELETE FROM export_run WHERE target_date = '2026-12-29'");
        when(stationNumbers.getNumbers()).thenReturn(Map.of("001-S1", "103"));
        exportAiFiles.execute();
        assertThat(status()).isEqualTo("SUCCEEDED");
        assertThat(scenario.content(KEY)).endsWith(",C1,103\n");

        rows.run("UPDATE station_copy SET updated_at = '2026-12-02T00:00:00+09:00'");
        centers("C2", "001-S1");
        scenario.at("2026-12-30T03:00:00+09:00");
        exportAiFiles.execute();
        assertThat(scenario.content("stations/001/2026-12-30.csv")).endsWith(",C2,103\n");
    }

    @Test
    @DisplayName("F-PRD-08 3단계 번호가 비었거나 응답에 없는 대여소는 저장한 번호를 비우고, 빈 목록이면 모두 비운다")
    void clearsMissingNumbers() {
        scenario.station("001-S1", "가", "OPERATING");
        scenario.station("001-S2", "나", "CLOSED");
        rows.run("UPDATE station_copy SET station_no = 'N-' || station_id");
        when(stationNumbers.getNumbers()).thenReturn(Map.of("001-S2", "2"));
        exportAiFiles.execute();
        assertThat(copies()).containsExactly("001-S1 - -", "001-S2 - 2");

        scenario.at("2026-12-30T03:00:00+09:00");
        when(stationNumbers.getNumbers()).thenReturn(Map.of());
        exportAiFiles.execute();
        assertThat(copies()).containsExactly("001-S1 - -", "001-S2 - -");
    }

    @Test
    @DisplayName("F-PRD-08 E3 integration이나 field-ops의 답을 쓸 수 없으면 마지막 값으로 올린다")
    void keepsLastValues() {
        scenario.station("001-S1", "가", "OPERATING");
        rows.run("UPDATE station_copy SET center_id = 'C1', station_no = '102'");
        when(fieldOps.getCenters()).thenThrow(new IllegalStateException("응답 없음"));
        when(stationNumbers.getNumbers()).thenThrow(new IllegalStateException("잘못된 응답"));

        exportAiFiles.execute();

        assertThat(copies()).containsExactly("001-S1 C1 102");
        assertThat(status()).isEqualTo("SUCCEEDED");
        assertThat(scenario.content(KEY)).endsWith(",C1,102\n");
    }

    @Test
    @DisplayName("F-PRD-08 E3 한쪽만 답하지 않으면 답한 쪽의 값은 맞춘다")
    void alignsAnsweredSide() {
        scenario.station("001-S1", "가", "OPERATING");
        rows.run("UPDATE station_copy SET center_id = 'C1', station_no = '102'");
        when(fieldOps.getCenters()).thenThrow(new IllegalStateException("응답 없음"));
        when(stationNumbers.getNumbers()).thenReturn(Map.of("001-S1", "103"));
        exportAiFiles.execute();
        assertThat(copies()).containsExactly("001-S1 C1 103");

        Mockito.reset(fieldOps);
        centers("C2", "001-S1");
        when(stationNumbers.getNumbers()).thenThrow(new IllegalStateException("잘못된 응답"));
        scenario.at("2026-12-30T03:00:00+09:00");
        exportAiFiles.execute();
        assertThat(copies()).containsExactly("001-S1 C2 103");
    }

    @Test
    @DisplayName("F-PRD-08 E4 D-PRD-36 마감이 지나 이틀 이어 올리지 못해도 경보를 보낸다")
    void alertsAfterDeadline() {
        scenario.station("001-S1", "가", "OPERATING");
        scenario.at("2026-12-29T03:50:00+09:00");
        exportAiFiles.execute();
        assertThat(scenario.alerts()).isEmpty();

        scenario.at("2026-12-30T03:50:00+09:00");
        exportAiFiles.execute();
        assertThat(scenario.alertIds()).containsExactly("STATION_MASTER:2026-12-30");
    }

    @Test
    @DisplayName("F-PRD-08 E4 올리기 마감이 지났으면 올리지 않고 실패로 남긴다. 지난 날짜는 다시 만들지 않고 다음 날 파일에 담는다")
    void failsAfterDeadline() {
        scenario.station("001-S1", "가", "OPERATING");
        scenario.at("2026-12-29T03:50:00+09:00");
        exportAiFiles.execute();
        assertThat(status()).isEqualTo("FAILED");
        assertThat(scenario.keys()).containsExactly("forecast-errors/001/2026-12-28.csv");

        scenario.at("2026-12-30T03:49:59+09:00");
        exportAiFiles.execute();
        assertThat(scenario.keys())
                .filteredOn(key -> key.startsWith("stations/"))
                .containsExactly("stations/001/2026-12-30.csv");
        assertThat(scenario.runs()).contains("STATION_MASTER 12-29 FAILED 1");
    }
}
