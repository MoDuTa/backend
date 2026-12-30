package com.moduta.rental.regional.infra.event.consume;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.TENANT;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.json;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.event.testing.EventEnvelopes;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.fee.FeeRows;
import com.moduta.rental.regional.application.fee.ReportFeeDelays;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

@CopyTest
class ChargeProcessedHandlerTest {

    private static final String RENTAL = "001-R1";

    @Autowired
    ChargeProcessedHandler handler;

    @Autowired
    ReportFeeDelays reportFeeDelays;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    FeeRows fees;

    @BeforeEach
    void prepare() {
        fees = new FeeRows(fixture);
    }

    @Test
    @DisplayName("F-RNT-22 2·3단계 반영 완료면 받은 차수 이하의 다시 보내기를 멈추고 더 큰 차수의 대기는 둔다")
    void appliesUpToRevision() {
        fees.addRental(RENTAL, 1000);
        fees.addRevision(RENTAL, 2, 500, START);
        fees.addRevision(RENTAL, 3, 0, START);

        handler.handle(applied(2));

        assertThat(fees.results(RENTAL)).containsExactly("1 SUPERSEDED", "2 APPLIED", "3 대기");
        assertThat(fixture.texts("SELECT revision::text FROM rental_fee WHERE next_send_at IS NOT NULL"))
                .containsExactly("3");
        assertThat(fixture.count("anomaly")).isZero();
    }

    @Test
    @DisplayName("F-RNT-22 2·3단계 최종 거절이면 그 차수만 멈추고 사유와 함께 이상 건을 한 번 남긴다")
    void rejectsOnlyRevision() {
        fees.addRental(RENTAL, 1000);
        fees.addRevision(RENTAL, 2, 500, START);
        fees.addRevision(RENTAL, 3, 0, START);

        handler.handle(rejected(2));

        assertThat(fees.results(RENTAL)).containsExactly("1 대기", "2 REJECTED", "3 대기");
        assertThat(fixture.row("SELECT * FROM rental_fee WHERE revision = 2"))
                .containsEntry("reject_reason", "AMOUNT_INCREASED");
        Map<String, Object> anomaly = fixture.row("SELECT *, evidence::text AS evidence_text FROM anomaly");
        assertThat(anomaly)
                .containsEntry("anomaly_type", "FEE_REJECTED")
                .containsEntry("related_id", RENTAL)
                .containsEntry("bike_no", BIKE)
                .containsEntry("dedupe_key", RENTAL + ":2")
                .containsEntry("status", "OPEN");
        JsonNode evidence = json(String.valueOf(anomaly.get("evidence_text")));
        assertThat(evidence.get("rejectReason").asString()).isEqualTo("AMOUNT_INCREASED");
        assertThat(evidence.get("processedAt").asString()).isEqualTo("2026-12-24T09:00:05+09:00");
    }

    @Test
    @DisplayName("F-RNT-22 2단계 더 큰 차수의 완료가 먼저 와 대기 표시가 없어도 거절 기록은 남긴다")
    void recordsLateRejection() {
        fees.addRental(RENTAL, 1000);
        fees.addRevision(RENTAL, 2, 500, START);

        handler.handle(applied(2));
        handler.handle(rejected(1));

        assertThat(fees.results(RENTAL)).containsExactly("1 SUPERSEDED", "2 APPLIED");
        assertThat(fees.anomalies()).containsExactly("FEE_REJECTED 001-R1 OPEN");
    }

    @Test
    @DisplayName("F-RNT-22 3단계 대기 중인 차수가 없으면 요금 반영 지연만 시스템이 닫고 최종 거절 이상 건은 둔다")
    void closesOnlyDelay() {
        fees.addRental(RENTAL, 1000);
        fees.addRevision(RENTAL, 2, 500, START);
        clock.advance(Duration.ofMinutes(30));
        reportFeeDelays.execute();

        handler.handle(rejected(1));
        assertThat(fees.anomalies()).containsExactlyInAnyOrder("FEE_DELAY 001-R1 OPEN", "FEE_REJECTED 001-R1 OPEN");

        handler.handle(applied(2));
        assertThat(fees.anomalies()).containsExactlyInAnyOrder("FEE_DELAY 001-R1 CLOSED", "FEE_REJECTED 001-R1 OPEN");
        assertThat(fixture.row("SELECT * FROM anomaly WHERE anomaly_type = 'FEE_DELAY'"))
                .containsEntry("closed_by", "SYSTEM");
    }

    @ParameterizedTest
    @CsvSource({"001-R9, 1", "001-R1, 2"})
    @DisplayName("F-RNT-22 E1, D-RNT-233 모르는 대여 번호나 그 대여에 없는 차수는 이상 건만 한 번 남기고 다른 차수는 두지 않고 계속 보낸다")
    void leavesUnknown(String rentalId, int revision) {
        fees.addRental(RENTAL, 1000);

        for (int i = 0; i < 2; i++) {
            handler.handle(event(rentalId, revision, "\"APPLIED\"", "null"));
        }

        assertThat(fees.anomalies()).containsExactly("UNKNOWN_RENTAL %s OPEN".formatted(rentalId));
        assertThat(fees.results(RENTAL)).containsExactly("1 대기");
    }

    @Test
    @DisplayName("F-RNT-22 E2 같은 결과가 다시 와도 표시를 되돌리거나 이상 건을 다시 만들지 않는다. 관리자가 닫은 뒤에도 같다")
    void ignoresRepeated() {
        fees.addRental(RENTAL, 1000);
        handler.handle(rejected(1));
        Map<String, Object> first = fixture.row("SELECT * FROM rental_fee");
        fixture.jdbc()
                .sql("UPDATE anomaly SET status = 'CLOSED', closed_by = 'ADMIN', closed_at = occurred_at")
                .update();

        clock.advance(Duration.ofHours(1));
        handler.handle(rejected(1));

        assertThat(fixture.row("SELECT * FROM rental_fee")).isEqualTo(first);
        assertThat(fees.anomalies()).containsExactly("FEE_REJECTED 001-R1 CLOSED");
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-22 두 차수의 결과를 두 pod가 함께 받아도 모두 반영하고 요금 반영 지연을 닫는다")
    void appliesTogether() {
        fees.addRental(RENTAL, 1000);
        fees.addRevision(RENTAL, 2, 500, START);
        clock.advance(Duration.ofMinutes(30));
        reportFeeDelays.execute();

        var outcomes = ConcurrentCalls.together(() -> handle(rejected(1)), () -> handle(applied(2)));

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(fees.results(RENTAL)).doesNotContain("1 대기", "2 대기");
        assertThat(fees.anomalies()).containsExactlyInAnyOrder("FEE_DELAY 001-R1 CLOSED", "FEE_REJECTED 001-R1 OPEN");
    }

    @Test
    @DisplayName("API 명세서 5장 다른 지자체의 결과는 처리하지 않는다")
    void skipsOtherTenant() {
        handler.handle(EventEnvelopes.of("EV-BIL-01", "002", payload("002-R1", "1", "\"APPLIED\"", "null")));

        assertThat(fixture.count("anomaly")).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"rentalId", "revision", "result", "processedAt"})
    @DisplayName("EV-BIL-01 필수값이 없으면 다시 시도하지 않고 실패 토픽으로 보낸다")
    void rejectsMissingField(String field) {
        assertUnreadable(EventEnvelopes.of(
                "EV-BIL-01",
                TENANT,
                payload(RENTAL, "1", "\"APPLIED\"", "null").replace("\"" + field + "\"", "\"unknown\"")));
    }

    @Test
    @DisplayName("EV-BIL-01 지자체가 없거나 번호와 다르거나, 차수·결과·거절 사유가 계약과 다르면 실패 토픽으로 보낸다")
    void rejectsInvalidValues() {
        assertUnreadable(EventEnvelopes.of("EV-BIL-01", null, payload(RENTAL, "1", "\"APPLIED\"", "null")));
        assertUnreadable(EventEnvelopes.of("EV-BIL-01", TENANT, payload("002-R1", "1", "\"APPLIED\"", "null")));
        assertUnreadable(event(RENTAL, 0, "\"APPLIED\"", "null"));
        assertUnreadable(event(RENTAL, 1, "\"UNKNOWN\"", "null"));
        assertUnreadable(event(RENTAL, 1, "\"REJECTED\"", "null"));
    }

    private void assertUnreadable(EventEnvelope event) {
        assertThatExceptionOfType(UnreadableEventException.class).isThrownBy(() -> handler.handle(event));
        assertThat(fixture.count("anomaly")).isZero();
    }

    private boolean handle(EventEnvelope event) {
        handler.handle(event);
        return true;
    }

    private static EventEnvelope applied(int revision) {
        return event(RENTAL, revision, "\"APPLIED\"", "null");
    }

    private static EventEnvelope rejected(int revision) {
        return event(RENTAL, revision, "\"REJECTED\"", "\"AMOUNT_INCREASED\"");
    }

    private static EventEnvelope event(String rentalId, int revision, String result, String rejectReason) {
        return EventEnvelopes.of(
                "EV-BIL-01", TENANT, payload(rentalId, String.valueOf(revision), result, rejectReason));
    }

    private static String payload(String rentalId, String revision, String result, String rejectReason) {
        return """
                {"rentalId":"%s","revision":%s,"userId":null,"result":%s,"rejectReason":%s,"amount":1000,
                 "processedAt":"2026-12-24T09:00:05+09:00"}
                """.formatted(rentalId, revision, result, rejectReason);
    }
}
