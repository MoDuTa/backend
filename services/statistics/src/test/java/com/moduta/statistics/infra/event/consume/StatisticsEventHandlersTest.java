package com.moduta.statistics.infra.event.consume;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.event.testing.EventEnvelopes;
import com.moduta.common.testsupport.IntegrationTest;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
@SpringBootTest
class StatisticsEventHandlersTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class ClockConfig {
        @Bean
        @Primary
        MovableClock testClock() {
            return MovableClock.at("2026-12-20T12:00:00");
        }
    }

    @Autowired
    MovableClock clock;

    @Autowired
    RideEndedHandler rideEndedHandler;

    @Autowired
    TenantCreatedHandler tenantCreatedHandler;

    @Autowired
    TenantStatusChangedHandler tenantStatusChangedHandler;

    @Autowired
    TenantInfoChangedHandler tenantInfoChangedHandler;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void resetClock() {
        clock.moveTo(OffsetDateTime.parse("2026-12-20T12:00:00+09:00").toZonedDateTime());
    }

    @Test
    @DisplayName("F-STT-03 EV-RNT-03·EV-TNT-01~03 이벤트 처리기가 명세 예시 봉투를 반영하고 중복 전달에도 1회만 집계한다")
    void processesValidEnvelopesIdempotently() {
        EventEnvelope created = EventEnvelopes.of("EV-TNT-01", "001", """
                {
                  "tenantId": "001",
                  "tenantName": "가람시",
                  "infoChangeNo": 1,
                  "operationStatus": "REGISTERED",
                  "flags": { "isSelectable": false },
                  "appliedNo": 1,
                  "latestChangeNo": 1,
                  "appliedAt": "2026-12-19T09:00:00+09:00"
                }
                """);
        tenantCreatedHandler.handle(created);

        EventEnvelope infoChanged = EventEnvelopes.of("EV-TNT-03", "001", """
                {
                  "tenantId": "001",
                  "tenantName": "가람특례시",
                  "infoChangeNo": 2,
                  "changedFields": ["NAME"]
                }
                """);
        tenantInfoChangedHandler.handle(infoChanged);

        EventEnvelope statusChanged = EventEnvelopes.of("EV-TNT-02", "001", """
                {
                  "tenantId": "001",
                  "changeType": "APPLY",
                  "changeNo": 2,
                  "appliedNo": 2,
                  "previousAppliedNo": 1,
                  "operationStatus": "ACTIVE",
                  "flags": { "isSelectable": true },
                  "appliedAt": "2026-12-19T10:00:00+09:00",
                  "terminationType": null,
                  "endedAt": null,
                  "reservation": null,
                  "closedReservationNo": null
                }
                """);
        tenantStatusChangedHandler.handle(statusChanged);

        EventEnvelope rideEnded = EventEnvelopes.of("EV-RNT-03", "001", """
                {
                  "rentalId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
                  "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632040",
                  "bikeNo": "001-000123",
                  "startedAt": "2026-12-19T14:00:12+09:00",
                  "rentStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632101",
                  "dueAt": "2026-12-19T15:00:12+09:00",
                  "endedAt": "2026-12-19T15:20:40+09:00",
                  "returnStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632102",
                  "endReason": "RETURNED",
                  "isLateReturn": true,
                  "isNoCharge": false,
                  "isCorrection": false
                }
                """);
        rideEndedHandler.handle(rideEnded);
        rideEndedHandler.handle(rideEnded);

        assertThat(jdbc.sql("SELECT tenant_name FROM tenant_snapshot WHERE tenant_id = '001'")
                        .query(String.class)
                        .single())
                .isEqualTo("가람특례시");
        assertThat(jdbc.sql("SELECT is_listed FROM tenant_snapshot WHERE tenant_id = '001'")
                        .query(Boolean.class)
                        .single())
                .isTrue();
        assertThat(jdbc.sql("SELECT rental_count FROM usage_daily WHERE tenant_id = '001' AND use_date = '2026-12-19'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
        assertThat(jdbc.sql("SELECT unique_users FROM usage_daily WHERE tenant_id = '001' AND use_date = '2026-12-19'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
    }

    @Test
    @DisplayName("F-STT-03 필수 필드 누락·버전 불일치·잘못된 상태 코드는 UnreadableEventException을 던진다")
    void rejectsMalformedOrUnknownVersionEvents() {
        EventEnvelope missingNoCharge = EventEnvelopes.of("EV-RNT-03", "001", """
                {
                  "rentalId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632009",
                  "userId": "U1",
                  "startedAt": "2026-12-19T14:00:12+09:00",
                  "isCorrection": false
                }
                """);
        assertThatThrownBy(() -> rideEndedHandler.handle(missingNoCharge)).isInstanceOf(UnreadableEventException.class);

        EventEnvelope wrongVersion = new EventEnvelope(
                UUID.randomUUID(),
                "EV-RNT-03",
                2,
                OffsetDateTime.parse("2026-12-20T09:00:00+09:00"),
                "001",
                new JsonMapper().readTree("{}"));
        assertThatThrownBy(() -> rideEndedHandler.handle(wrongVersion)).isInstanceOf(UnreadableEventException.class);

        EventEnvelope badTenantStatus = EventEnvelopes.of("EV-TNT-02", "001", """
                {
                  "tenantId": "001",
                  "changeType": "APPLY",
                  "changeNo": 2,
                  "appliedNo": 2,
                  "previousAppliedNo": 1,
                  "operationStatus": "UNKNOWN_STATE",
                  "appliedAt": "2026-12-19T10:00:00+09:00"
                }
                """);
        assertThatThrownBy(() -> tenantStatusChangedHandler.handle(badTenantStatus))
                .isInstanceOf(UnreadableEventException.class);

        EventEnvelope unreadablePayload = EventEnvelopes.of("EV-RNT-03", "001", """
                {
                  "rentalId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632010",
                  "userId": "SENSITIVE-USER-ID-999",
                  "startedAt": "NOT-A-DATE-SENSITIVE-VALUE",
                  "isNoCharge": false,
                  "isCorrection": false
                }
                """);
        assertThatThrownBy(() -> rideEndedHandler.handle(unreadablePayload))
                .isInstanceOf(UnreadableEventException.class)
                .hasNoCause()
                .message()
                .contains("EV-RNT-03")
                .doesNotContain("NOT-A-DATE-SENSITIVE-VALUE")
                .doesNotContain("SENSITIVE-USER-ID-999");
    }
}
