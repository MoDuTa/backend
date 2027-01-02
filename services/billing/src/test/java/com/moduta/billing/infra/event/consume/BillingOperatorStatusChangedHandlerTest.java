package com.moduta.billing.infra.event.consume;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.event.testing.EventEnvelopes;
import com.moduta.common.event.testing.OutboxEvents;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 받은 내용은 account API 명세서의 예시에서 번호만 바꾼 것이다. */
@BillingTest
class BillingOperatorStatusChangedHandlerTest {

    private static final String CHANGED = """
            {"accountId":"OP1","status":"%s","stateVersion":%d,"changedAt":"2026-12-19T14:10:00+09:00"}""";

    @Autowired
    BillingOperatorStatusChangedHandler handler;

    @Autowired
    BillingFixture fixture;

    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("EV-ACC-08 지자체 없는 이벤트로 발급과 중지를 반영하고, 같은 이벤트가 다시 와도 배정을 한 번만 푼다")
    void applies() {
        handler.handle(EventEnvelopes.of("EV-ACC-08", null, CHANGED.formatted("ACTIVE", 1)));
        fixture.addCase("C1", "LATE_SUCCESS", "ORDER", "O1");
        fixture.assignCase("C1", "OP1", 1);

        EventEnvelope stopped = EventEnvelopes.of("EV-ACC-08", null, CHANGED.formatted("STOPPED", 2));
        handler.handle(stopped);
        handler.handle(stopped);

        assertThat(fixture.row("SELECT * FROM billing_operator"))
                .containsEntry("account_id", "OP1")
                .containsEntry("status", "STOPPED")
                .containsEntry("state_version", 2L);
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"accountId\":\"OP1\",\"status\":\"STOPPING\",\"stateVersion\":2}",
                "{\"accountId\":\"OP1\",\"status\":\"STOPPED\"}",
                "{\"status\":\"STOPPED\",\"stateVersion\":2}"
            })
    @DisplayName("EV-ACC-08 계약과 다른 내용이면 반영하지 않고 읽을 수 없는 이벤트로 알린다")
    void refusesBroken(String payload) {
        assertThatExceptionOfType(UnreadableEventException.class)
                .isThrownBy(() -> handler.handle(EventEnvelopes.of("EV-ACC-08", null, payload)));
        assertThat(fixture.count("billing_operator")).isZero();
    }
}
