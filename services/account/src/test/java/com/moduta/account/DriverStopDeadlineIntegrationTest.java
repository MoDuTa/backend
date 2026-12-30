package com.moduta.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.moduta.account.application.port.SessionReplica;
import com.moduta.account.application.staff.RecheckDriverStop;
import com.moduta.account.application.staff.StopDriver;
import com.moduta.account.infra.client.DriverLockClient;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.testing.MovableClock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** F-ACC-17·25 배송기사 계정 중지와 결과 재확인. 응답 직후의 세션 준비와 선점 회수 경합. */
@Import(DriverStopDeadlineIntegrationTest.ClockConfig.class)
class DriverStopDeadlineIntegrationTest extends StaffIntegrationSupport {
    @TestConfiguration(proxyBeanMethods = false)
    static class ClockConfig {
        @Bean
        MovableClock testClock() {
            return MovableClock.at("2026-12-29T10:00:00");
        }
    }

    @Autowired
    StopDriver stop;

    @Autowired
    RecheckDriverStop recheck;

    @MockitoBean
    DriverLockClient field;

    @Autowired
    MovableClock clock;

    @MockitoSpyBean
    SessionReplica replica;

    @ParameterizedTest
    @CsvSource({"0,LOCKED,CONFIRMED", "0,REJECTED,RESTORED", "10,LOCKED,CONFIRMED", "10,REJECTED,RESTORED"})
    @DisplayName("F-ACC-17·25 S5 2.9초에 받은 판정은 세션 준비가 3초를 넘어도 한 번 반영한다")
    void timelyResponse(int round, String result, String expected) {
        var master = staff("TENANT_MASTER", "001", "담당자");
        var driver = staff("DRIVER", "001", "배송기사").id();
        var input = new StopDriver.Command(driver, id(), "배송 업무 종료 요청");
        var start = startClock();
        if (round == 10) {
            // 첫 호출은 무응답이고, 아홉 번의 재확인에도 결론이 나지 않은 상태다.
            assertThat(stop.execute(master, input).status()).isEqualTo("PENDING");
            jdbc.sql("UPDATE driver_stop_request SET check_count=9, next_check_at=created_at")
                    .update();
        }
        boolean locked = "LOCKED".equals(result);
        doAnswer(call -> {
                    clock.advance(Duration.ofMillis(2900));
                    return ApiResponse.of(new DriverLockClient.Decision(
                            call.getArgument(2), driver, result, locked ? null : "ON_DUTY", locked ? 0 : 1, 0, start));
                })
                .when(field)
                .check(eq("001"), eq(driver), anyString(), any());
        doAnswer(call -> {
                    clock.advance(Duration.ofMillis(200));
                    recheck.execute();
                    return call.callRealMethod();
                })
                .when(replica)
                .prepare(driver, 3);

        if (round == 10) recheck.execute();
        assertThat(stop.execute(master, input).status()).isEqualTo(expected);
        verify(replica).prepare(driver, 3);
        verify(field, times(round == 10 ? 2 : 1)).check(any(), any(), any(), any());
        assertThat(jdbc.sql("SELECT count(*) FROM manual_check")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(events("EV-COM-01")).isZero();
        assertThat(events("EV-ACC-02")).isEqualTo(locked ? 1 : 0);
        assertThat(events("EV-ACC-09")).isEqualTo(!locked && round == 10 ? 1 : 0);
    }

    private Instant startClock() {
        var now =
                jdbc.sql("SELECT clock_timestamp()").query(OffsetDateTime.class).single();
        clock.moveTo(now.toZonedDateTime());
        return clock.instant();
    }

    @ParameterizedTest
    @CsvSource({"0,LOCKED", "1,REJECTED"})
    @DisplayName("F-ACC-17·25 S5 응답 자체가 3초를 넘으면 결과 반영 시간이 남아 있어도 미확정으로 둔다")
    void lateResponse(int round, String result) {
        var master = staff("TENANT_MASTER", "001", "담당자");
        var driver = staff("DRIVER", "001", "배송기사").id();
        var input = new StopDriver.Command(driver, id(), "배송 업무 종료 요청");
        var start = startClock();
        if (round == 1) {
            assertThat(stop.execute(master, input).status()).isEqualTo("PENDING");
            clock.advance(Duration.ofSeconds(5));
        }
        doAnswer(call -> {
                    clock.advance(Duration.ofMillis(3100));
                    boolean locked = "LOCKED".equals(result);
                    return ApiResponse.of(new DriverLockClient.Decision(
                            call.getArgument(2), driver, result, locked ? null : "ON_DUTY", locked ? 0 : 1, 0, start));
                })
                .when(field)
                .check(eq("001"), eq(driver), anyString(), any());
        if (round == 1) recheck.execute();
        assertThat(stop.execute(master, input).status()).isEqualTo("PENDING");
        verify(field, times(round + 1)).check(any(), any(), any(), any());
        verify(replica, never()).prepare(driver, 3);
        assertThat(events("EV-ACC-02") + events("EV-ACC-09")).isZero();
    }
}
