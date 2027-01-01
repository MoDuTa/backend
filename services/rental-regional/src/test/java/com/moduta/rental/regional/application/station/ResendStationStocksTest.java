package com.moduta.rental.regional.application.station;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.bike;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.bikeWithoutKey;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.json;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.station;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.application.copy.ApplyStationChange;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.port.StationStockEventPort;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** F-RNT-30 대여소별 재고 다시 보내기. 재고는 모두 09:00에 마지막으로 바뀌었다. */
@CopyTest
class ResendStationStocksTest {

    private static final String S1 = "001-S1";
    private static final String S2 = "001-S2";
    private static final String S3 = "001-S3";

    @Autowired
    ResendStationStocks resendStationStocks;

    @Autowired
    ApplyBikeChange applyBikeChange;

    @Autowired
    ApplyStationChange applyStationChange;

    @MockitoSpyBean
    StationStockEventPort events;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    @Test
    @DisplayName("F-RNT-30 2단계, D-RNT-155 다시 센 값이 같으면 같은 차수와 처음 바뀐 시각을 새 이벤트 번호로 다시 보낸다")
    void resendsSameStock() {
        addStation(S1, "OPERATING");
        addRentable(1, S1);
        addRentable(2, S1);
        fixture.setStock(S1, 2, 7);

        runAfter(Duration.ofHours(1));
        runAfter(Duration.ofHours(2));

        List<OutboxEvents.Saved> sent = stockEvents();
        assertThat(sent).extracting(OutboxEvents.Saved::eventId).hasSize(2).doesNotHaveDuplicates();
        assertThat(sent).extracting(OutboxEvents.Saved::messageKey).containsOnly(S1);
        assertThat(sent).extracting(OutboxEvents.Saved::payload).containsOnly(json("""
                        {"stationId":"001-S1","availableCount":2,"stockSeq":7,
                         "changedAt":"2026-12-24T09:00:00+09:00","isResend":true}
                        """));
        assertThat(occurredAt(sent.getFirst())).isEqualTo(START.plusHours(1));
        assertStock(S1, 2, 7, START);
        assertThat(fixture.count("anomaly")).isZero();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 5})
    @DisplayName("F-RNT-30 3단계, D-RNT-107 다시 센 값이 다르면 차수를 올려 보통의 변경으로 보내고 이상 건을 한 건 남긴다")
    void correctsMismatch(int savedCount) {
        addStation(S1, "OPERATING");
        addRentable(1, S1);
        addRentable(2, S1);
        fixture.setStock(S1, savedCount, 7);

        runAfter(Duration.ofHours(1));

        assertThat(stockEvents()).extracting(OutboxEvents.Saved::payload).containsExactly(json("""
                        {"stationId":"001-S1","availableCount":2,"stockSeq":8,
                         "changedAt":"2026-12-24T10:00:00+09:00","isResend":false}
                        """));
        assertStock(S1, 2, 8, START.plusHours(1));
        Map<String, Object> anomaly = fixture.row("SELECT * FROM anomaly");
        assertThat(anomaly)
                .containsEntry("anomaly_type", "STOCK_MISMATCH")
                .containsEntry("station_id", S1)
                .containsEntry("bike_no", null)
                .containsEntry("dedupe_key", "STOCK_MISMATCH:001-S1:8")
                .containsEntry("status", "OPEN");
        assertThat(json(anomaly.get("evidence").toString())).isEqualTo(json("""
                        {"savedCount":%d,"recountedCount":2,"stockSeq":8}
                        """.formatted(savedCount)));

        runAfter(Duration.ofHours(2));
        assertThat(stockEvents().getLast().payload().get("isResend").asBoolean())
                .isTrue();
        assertThat(fixture.count("anomaly")).isOne();
    }

    @Test
    @DisplayName("F-RNT-30 1단계, D-RNT-70 그 대여소에서 빌릴 수 있는 자전거만 센다")
    void countsRentableOnly() {
        addStation(S1, "OPERATING");
        addRentable(1, S1);
        addRentable(2, S2);
        addBike(3, S1, "INSPECTION");
        addBike(4, S1, "DEVICE_CHECK");
        applyBikeChange.execute(bikeWithoutKey(bikeNo(5), 1, "ACTIVE"));
        fixture.placeIdle(bikeNo(5), S1);
        addRentable(6, S1);
        fixture.restrict(bikeNo(6), "BREAKDOWN_REPORT", null, 1);
        addRentable(7, S1);
        fixture.restrict(bikeNo(7), "LTE_FAULT", null, 2);
        fixture.jdbc()
                .sql("UPDATE usage_restriction SET applied_seq = 2 WHERE bike_no = ?")
                .param(bikeNo(7))
                .update();
        addRentable(8, S1);
        fixture.jdbc()
                .sql("UPDATE bike_usage SET usage_status = 'IN_TRANSIT' WHERE bike_no = ?")
                .param(bikeNo(8))
                .update();
        fixture.setStock(S1, 9, 1);

        runAfter(Duration.ofHours(1));

        // 1번과, bike가 지정을 이미 반영했고 사본이 운영인 7번
        assertStock(S1, 2, 2, START.plusHours(1));
    }

    @Test
    @DisplayName("F-RNT-30 1단계 폐쇄된 대여소와 한 번도 바뀌지 않은 0대 대여소는 보내지 않고, 1대에서 0대로 준 대여소는 보낸다")
    void choosesStations() {
        addStation(S1, "CLOSED");
        fixture.setStock(S1, 3, 4);
        addStation(S2, "OPERATING");
        addStation(S3, "OPERATING");
        addRentable(1, S3);
        fixture.setStock(S3, 1, 1);
        applyBikeChange.execute(bike(bikeNo(1), 2, "INSPECTION"));
        long before = stockEvents().size();

        runAfter(Duration.ofHours(1));

        assertThat(stockEvents().stream().skip(before))
                .extracting(OutboxEvents.Saved::payload)
                .containsExactly(json("""
                        {"stationId":"001-S3","availableCount":0,"stockSeq":2,
                         "changedAt":"2026-12-24T09:00:00+09:00","isResend":true}
                        """));
        assertStock(S1, 3, 4, START);
        assertThat(stock(S2)).containsEntry("available_count", 0).containsEntry("stock_seq", 0L);
        assertThat(stock(S2).get("recounted_at")).isNotNull();
        assertThat(fixture.count("anomaly")).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"WAIT_INSTALL", "PAUSED"})
    @DisplayName("F-RNT-30 1단계 운영하지 않아도 폐쇄되지 않은 대여소는 다시 보낸다")
    void includesNotOperating(String status) {
        addStation(S1, status);
        addRentable(1, S1);
        fixture.setStock(S1, 1, 1);

        runAfter(Duration.ofHours(1));

        assertThat(stockEvents()).hasSize(1);
    }

    @Test
    @DisplayName("F-RNT-30 1단계 거치가 먼저 와서 대여소 사본이 아직 없는 대여소도 다시 보낸다")
    void includesStationWithoutCopy() {
        addRentable(1, S1);
        fixture.setStock(S1, 1, 1);

        runAfter(Duration.ofHours(1));

        assertThat(stockEvents()).hasSize(1);
    }

    @Test
    @DisplayName("F-RNT-30 1단계 재고 행이 없던 대여소는 0대, 차수 0에서 시작해 실제 수량을 차수 1로 보낸다")
    void startsMissingStock() {
        addStation(S1, "OPERATING");
        addRentable(1, S1);

        runAfter(Duration.ofHours(1));

        assertThat(stockEvents()).extracting(OutboxEvents.Saved::payload).containsExactly(json("""
                        {"stationId":"001-S1","availableCount":1,"stockSeq":1,
                         "changedAt":"2026-12-24T10:00:00+09:00","isResend":false}
                        """));
        assertThat(fixture.row("SELECT * FROM anomaly")).containsEntry("dedupe_key", "STOCK_MISMATCH:001-S1:1");
    }

    @Test
    @DisplayName("F-RNT-30 E2 한 대여소를 보내지 못해도 나머지는 보내고, 보내지 못한 곳은 다음 회차에 다시 보낸다")
    void continuesAfterFailure() {
        for (String stationId : List.of(S1, S2, S3)) {
            addStation(stationId, "OPERATING");
            fixture.setStock(stationId, 0, 1);
        }
        doThrow(new IllegalStateException("보내기 실패"))
                .when(events)
                .publishAgain(
                        argThat(stock -> stock != null && stock.stationId().equals(S2)), any());

        assertThatThrownBy(() -> runAfter(Duration.ofHours(1))).hasMessage("보내기 실패");

        assertThat(stockEvents()).extracting(OutboxEvents.Saved::messageKey).containsExactly(S1, S3);
        assertThat(stock(S2)).containsEntry("recounted_at", null);

        doCallRealMethod().when(events).publishAgain(any(), any());
        runAfter(Duration.ofHours(2));
        assertThat(stockEvents()).extracting(OutboxEvents.Saved::messageKey).containsExactly(S1, S3, S1, S2, S3);
    }

    @Test
    @DisplayName("F-RNT-30, ERD 3.24 잠금이 풀려 다시 돌아도 50분 안에 센 대여소는 다시 세지 않는다")
    void skipsRecentlyCounted() {
        addStation(S1, "OPERATING");
        fixture.setStock(S1, 0, 1);

        runAfter(Duration.ofHours(1));
        runAfter(Duration.ofHours(1).plusMinutes(50));
        assertThat(stockEvents()).hasSize(1);

        runAfter(Duration.ofHours(1).plusMinutes(50).plusSeconds(1));
        assertThat(stockEvents()).hasSize(2);
    }

    private void runAfter(Duration elapsed) {
        clock.moveTo(START.plus(elapsed).toZonedDateTime());
        resendStationStocks.execute();
    }

    private void addStation(String stationId, String status) {
        applyStationChange.execute(station(stationId, 1, status), false);
    }

    private void addRentable(int number, String stationId) {
        addBike(number, stationId, "ACTIVE");
    }

    private void addBike(int number, String stationId, String operationStatus) {
        applyBikeChange.execute(bike(bikeNo(number), 1, operationStatus));
        fixture.placeIdle(bikeNo(number), stationId);
    }

    private static String bikeNo(int number) {
        return "001-%06d".formatted(number);
    }

    private List<OutboxEvents.Saved> stockEvents() {
        return OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-05");
    }

    private OffsetDateTime occurredAt(OutboxEvents.Saved event) {
        return fixture.jdbc()
                .sql("SELECT occurred_at FROM outbox_event WHERE event_id = CAST(? AS uuid)")
                .param(event.eventId())
                .query(OffsetDateTime.class)
                .single();
    }

    private Map<String, Object> stock(String stationId) {
        return fixture.row("SELECT * FROM station_stock WHERE station_id = '%s'".formatted(stationId));
    }

    private void assertStock(String stationId, int availableCount, long stockSeq, OffsetDateTime changedAt) {
        assertThat(stock(stationId))
                .containsEntry("available_count", availableCount)
                .containsEntry("stock_seq", stockSeq);
        assertThat(fixture.jdbc()
                        .sql("SELECT changed_at FROM station_stock WHERE station_id = ?")
                        .param(stationId)
                        .query(OffsetDateTime.class)
                        .single())
                .isEqualTo(changedAt);
    }
}
