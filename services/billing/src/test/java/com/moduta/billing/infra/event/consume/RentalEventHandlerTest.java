package com.moduta.billing.infra.event.consume;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.event.testing.EventEnvelopes;
import com.moduta.common.event.testing.OutboxEvents;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;

/** 받은 내용은 Rent API 명세서의 EV-RNT-01·02·08 예시에서 번호만 바꾼 것이다. */
@BillingTest
class RentalEventHandlerTest {

    private static final String CONFIRMED = """
            {"rentalId":"001-R1","rentRequestId":"001-R1","userId":"U1","passId":"P1","bikeNo":"001-000123",
             "rentStationId":"001-S1","startedAt":"2026-12-19T14:00:12+09:00","dueAt":"2026-12-19T15:00:12+09:00"}""";
    private static final String FEE = """
            {"rentalId":"001-R1","rentRequestId":"001-R1","userId":"U1","passId":"P1","feeRevision":1,"amount":3000,
             "endReason":"RETURNED","startedAt":"2026-12-19T14:00:12+09:00","endedAt":"2026-12-19T15:20:40+09:00",
             "returnStationId":"001-S2","isNoCharge":false,"correctionCause":null,"policyVersion":"V12"}""";
    private static final String RELEASED = """
            {"rentRequestId":"001-R1","passId":"P1","userId":"U1","failReason":"NOT_EXECUTED"}""";

    @Autowired
    RentConfirmedHandler rentConfirmed;

    @Autowired
    FeeConfirmedHandler feeConfirmed;

    @Autowired
    PassMarkReleasedHandler passMarkReleased;

    @Autowired
    KafkaListenerEndpointRegistry listeners;

    @Autowired
    BillingFixture fixture;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void addPass() {
        fixture.addPass("P1", "U1", "001");
    }

    @Test
    @DisplayName("EV-RNT-01·02·08 지자체마다 따로 있는 지역 rental의 토픽을 모두 받는다")
    void listensToRegions() {
        List<String> topics = listeners.getListenerContainers().stream()
                .flatMap(container -> {
                    String[] names = container.getContainerProperties().getTopics();
                    return names == null ? Stream.empty() : Arrays.stream(names);
                })
                .toList();

        assertThat(topics)
                .contains(
                        "001.rental.rent-confirmed",
                        "002.rental.rent-confirmed",
                        "001.rental.fee-confirmed",
                        "002.rental.fee-confirmed",
                        "001.rental.pass-mark-released",
                        "002.rental.pass-mark-released");
    }

    @Test
    @DisplayName("EV-RNT-01 대여 확정을 받아 이용권의 유효기간을 시작한다")
    void confirms() {
        rentConfirmed.handle(event("EV-RNT-01", CONFIRMED));

        assertThat(fixture.row("SELECT * FROM pass_usage"))
                .containsEntry("status", "USED")
                .containsEntry("rental_id", "001-R1");
        assertThat(fixture.row("SELECT * FROM pass"))
                .containsEntry(
                        "started_at",
                        Timestamp.from(
                                OffsetDateTime.parse("2026-12-19T05:00:12Z").toInstant()));
    }

    @Test
    @DisplayName("EV-RNT-02 요금 확정을 받아 미납을 등록하고, 같은 확정이 새 이벤트로 다시 오면 결과만 다시 알린다")
    void charges() {
        feeConfirmed.handle(event("EV-RNT-02", FEE));
        feeConfirmed.handle(event("EV-RNT-02", FEE));

        assertThat(fixture.row("SELECT * FROM arrears"))
                .containsEntry("amount", 3_000)
                .containsEntry("reason", "RETURNED");
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-01")).hasSize(2);
    }

    @Test
    @DisplayName("EV-RNT-02 요금 없이 종료 표시와 빈 회원 번호를 읽는다")
    void readsNoCharge() {
        feeConfirmed.handle(event(
                "EV-RNT-02",
                FEE.replace("3000", "0")
                        .replace("\"isNoCharge\":false", "\"isNoCharge\":true")
                        .replace("\"userId\":\"U1\"", "\"userId\":null")));

        assertThat(fixture.row("SELECT * FROM pass_usage")).containsEntry("status", "INVALID");
        assertThat(fixture.row("SELECT * FROM rental_charge"))
                .containsEntry("is_no_charge_end", true)
                .containsEntry("is_user_withdrawn", true);
    }

    @Test
    @DisplayName("EV-RNT-08 사용 표시 해제를 받고, 탈퇴한 회원이라 회원 번호가 비어도 해제한다")
    void releases() {
        fixture.addUsage("001-R1", "P1", "U1", "001", "MARKED");

        passMarkReleased.handle(event("EV-RNT-08", RELEASED.replace("\"U1\"", "null")));

        assertThat(fixture.row("SELECT * FROM pass_usage")).containsEntry("status", "RELEASED");
    }

    @Test
    @DisplayName("EV-RNT-01·02·08 필수값이 없거나 저장한 것과 어긋난 이벤트는 재시도 없이 실패 토픽으로 보낸다")
    void refusesUnreadable() {
        refused(
                rentConfirmed::handle,
                "EV-RNT-01",
                CONFIRMED.replace("\"rentalId\":\"001-R1\"", "\"rentalId\":null"),
                CONFIRMED.replace("\"rentRequestId\":\"001-R1\"", "\"rentRequestId\":\"\""),
                CONFIRMED.replace("\"U1\"", "null"),
                CONFIRMED.replace("\"P1\"", "null"),
                CONFIRMED.replace("\"2026-12-19T14:00:12+09:00\"", "null"),
                CONFIRMED.replace("\"P1\"", "\"P9\""),
                CONFIRMED.replace("001-R1", "002-R1"));
        refused(
                feeConfirmed::handle,
                "EV-RNT-02",
                FEE.replace("\"feeRevision\":1", "\"feeRevision\":0"),
                FEE.replace("\"feeRevision\":1", "\"feeRevision\":null"),
                FEE.replace("3000", "-1"),
                FEE.replace("3000", "null"),
                FEE.replace("\"RETURNED\"", "null"),
                FEE.replace("\"isNoCharge\":false", "\"isNoCharge\":null"),
                FEE.replace("\"isNoCharge\":false", "\"isNoCharge\":true"),
                FEE.replace("\"U1\"", "\"U2\""));
        refused(
                passMarkReleased::handle,
                "EV-RNT-08",
                RELEASED.replace("\"001-R1\"", "null"),
                RELEASED.replace("\"P1\"", "null"),
                RELEASED.replace("001-R1", "002-R1"));

        assertThat(fixture.count("pass_usage")).isZero();
        assertThat(fixture.count("rental_charge")).isZero();
        assertThat(fixture.count("outbox_event")).isZero();
    }

    @Test
    @DisplayName("EV-RNT-02 더 큰 확정 차수는 요금 정정으로 받아 미납을 줄이고, 다시 와도 한 번만 반영한다")
    void corrects() {
        feeConfirmed.handle(event("EV-RNT-02", FEE.replace("RETURNED", "THEFT_CONVERTED")));
        String correction = FEE.replace("\"feeRevision\":1", "\"feeRevision\":2")
                .replace("3000", "1000")
                .replace("\"correctionCause\":null", "\"correctionCause\":\"THEFT_RECOVERED\"");

        feeConfirmed.handle(event("EV-RNT-02", correction));
        feeConfirmed.handle(event("EV-RNT-02", correction));

        assertThat(fixture.row("SELECT * FROM arrears")).containsEntry("amount", 1_000);
        assertThat(fixture.count("charge_correction")).isOne();
    }

    private static void refused(Consumer<EventEnvelope> handler, String eventType, String... payloads) {
        for (String payload : payloads) {
            assertThatExceptionOfType(UnreadableEventException.class)
                    .as(payload)
                    .isThrownBy(() -> handler.accept(event(eventType, payload)));
        }
    }

    private static EventEnvelope event(String eventType, String payload) {
        return EventEnvelopes.of(eventType, "001", payload);
    }
}
