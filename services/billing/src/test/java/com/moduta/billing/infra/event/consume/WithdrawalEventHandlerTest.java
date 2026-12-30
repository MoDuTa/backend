package com.moduta.billing.infra.event.consume;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.event.testing.EventEnvelopes;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;

/** 받은 내용은 Account API 명세서의 EV-ACC-03·04 예시에서 번호만 바꾼 것이다. 회원 단위 이벤트라 봉투에 지자체가 없다. */
@BillingTest
class WithdrawalEventHandlerTest {

    private static final String CANCELED = """
            {"userId":"U1","withdrawalRequestId":"W1"}""";
    private static final String CONFIRMED = """
            {"userId":"U1","withdrawalRequestId":"W1","confirmedAt":"2026-12-19T18:00:04+09:00"}""";

    @Autowired
    WithdrawalCanceledHandler canceledHandler;

    @Autowired
    WithdrawalConfirmedHandler confirmedHandler;

    @Autowired
    KafkaListenerEndpointRegistry listeners;

    @Autowired
    BillingFixture fixture;

    @Test
    @DisplayName("EV-ACC-03·04 account의 탈퇴 취소와 확정 토픽을 받는다")
    void listens() {
        List<String> topics = listeners.getListenerContainers().stream()
                .flatMap(container -> {
                    String[] names = container.getContainerProperties().getTopics();
                    return names == null ? Stream.empty() : Arrays.stream(names);
                })
                .toList();

        assertThat(topics).contains("central.account.withdrawal-canceled", "central.account.withdrawal-confirmed");
    }

    @Test
    @DisplayName("EV-ACC-03 탈퇴 취소를 받아 잠금을 풀고, 새 이벤트로 다시 와도 결과가 같다")
    void cancels() {
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");

        canceledHandler.handle(event("EV-ACC-03", CANCELED));
        canceledHandler.handle(event("EV-ACC-03", CANCELED));

        assertThat(fixture.row("SELECT * FROM withdrawal_lock")).containsEntry("status", "CANCELED");
    }

    @Test
    @DisplayName("EV-ACC-04 탈퇴 확정을 받아 이벤트에 담긴 확정 시각으로 소멸시키고, 새 이벤트로 다시 와도 결과가 같다")
    void confirms() {
        fixture.addPass("P1", "U1", "001");
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");

        confirmedHandler.handle(event("EV-ACC-04", CONFIRMED));
        confirmedHandler.handle(event("EV-ACC-04", CONFIRMED));

        assertThat(fixture.row("SELECT * FROM withdrawal_lock")).containsEntry("status", "CONFIRMED");
        assertThat(fixture.row("SELECT * FROM pass"))
                .containsEntry("status", "VOID")
                .containsEntry(
                        "ended_at",
                        Timestamp.from(OffsetDateTime.parse("2026-12-19T18:00:04+09:00")
                                .toInstant()));
        assertThat(fixture.count("ops_case")).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"userId\":\"U1\"}", "{\"withdrawalRequestId\":\"W1\"}"})
    @DisplayName("EV-ACC-03 필수값이 없으면 다시 시도하지 않고 실패 토픽으로 보낸다")
    void rejectsUnreadableCancel(String payload) {
        assertThatExceptionOfType(UnreadableEventException.class)
                .isThrownBy(() -> canceledHandler.handle(event("EV-ACC-03", payload)));
        assertThat(fixture.count("withdrawal_lock")).isZero();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"withdrawalRequestId\":\"W1\",\"confirmedAt\":\"2026-12-19T18:00:04+09:00\"}",
                "{\"userId\":\"U1\",\"confirmedAt\":\"2026-12-19T18:00:04+09:00\"}",
                "{\"userId\":\"U1\",\"withdrawalRequestId\":\"W1\"}"
            })
    @DisplayName("EV-ACC-04 필수값이 없으면 다시 시도하지 않고 실패 토픽으로 보내며, 충돌로 남기지 않는다")
    void rejectsUnreadableConfirm(String payload) {
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");

        assertThatExceptionOfType(UnreadableEventException.class)
                .isThrownBy(() -> confirmedHandler.handle(event("EV-ACC-04", payload)));

        assertThat(fixture.row("SELECT * FROM withdrawal_lock")).containsEntry("status", "PROCESSING");
        assertThat(fixture.count("ops_case")).isZero();
    }

    private static EventEnvelope event(String type, String payload) {
        return EventEnvelopes.of(type, null, payload);
    }
}
