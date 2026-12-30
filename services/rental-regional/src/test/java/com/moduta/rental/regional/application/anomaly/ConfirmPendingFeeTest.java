package com.moduta.rental.regional.application.anomaly;

import static com.moduta.rental.regional.application.anomaly.ExceptionFixture.ADMIN;
import static com.moduta.rental.regional.application.anomaly.ExceptionFixture.ANOMALY;
import static com.moduta.rental.regional.application.anomaly.ExceptionFixture.RENTAL;
import static com.moduta.rental.regional.application.anomaly.ExceptionFixture.USER;
import static com.moduta.rental.regional.application.anomaly.ExceptionFixture.time;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.rental.regional.application.anomaly.dto.ConfirmPendingFeeCommand;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.anomaly.AnomalyType;
import com.moduta.rental.regional.domain.rental.FirstFee;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 지금은 2026-12-24 09:00이고, 대여는 12-19 14:00에 시작해 15:00까지 타기로 했다. */
@CopyTest
class ConfirmPendingFeeTest {

    @Autowired
    ConfirmPendingFee confirmPendingFee;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MovableClock clock;

    ExceptionFixture fixture;

    @BeforeEach
    void setUp() {
        fixture = new ExceptionFixture(jdbc);
        fixture.addPolicy("P1", "2026-12-01T00:00:00");
    }

    @Test
    @DisplayName("F-RNT-15 요금 항목 없음 처리: 지정한 버전으로 첫 요금을 확정하고 이상 건을 닫고 요금 확정을 알린다")
    void confirmsFee() {
        fixture.addPendingRental(USER, "2026-12-19T15:20:28");

        FirstFee fee = confirm("P1");

        assertThat(fee.rentalId()).isEqualTo(RENTAL);
        assertThat(fee.policyVersion()).isEqualTo("P1");
        assertThat(fee.amount()).isEqualTo(1000);
        assertThat(fee.confirmedAt()).isAtSameInstantAs(START);
        assertThat(fixture.row("SELECT * FROM rental"))
                .containsEntry("policy_version", "P1")
                .containsEntry("charge_unit_minutes", 30)
                .containsEntry("unit_fee", 1000)
                .containsEntry("grace_minutes", 10)
                .containsEntry("fee_cap", null)
                .containsEntry("theft_hours", 4)
                .containsEntry("is_late_return", true)
                .containsEntry("fee_revision", 1)
                .containsEntry("is_fee_pending", false);
        Map<String, Object> saved = fixture.row("""
                SELECT revision, amount, end_reason, return_station_id, correction_cause, send_count,
                       CAST(extract(epoch FROM next_send_at - confirmed_at) AS integer) AS resend_after
                FROM rental_fee
                """);
        assertThat(saved)
                .containsEntry("revision", 1)
                .containsEntry("amount", 1000)
                .containsEntry("end_reason", "RETURNED")
                .containsEntry("return_station_id", "001-S2")
                .containsEntry("correction_cause", null)
                .containsEntry("send_count", 1)
                .containsEntry("resend_after", 600);
        assertThat(fixture.row("SELECT status, closed_by, closed_at IS NOT NULL AS has_closed_at FROM anomaly"))
                .containsEntry("status", "CLOSED")
                .containsEntry("closed_by", ADMIN)
                .containsEntry("has_closed_at", true);
    }

    @Test
    @DisplayName("F-RNT-15, D-RNT-141 확정하면 EV-RNT-02만 보내고 자리 해제와 대여 종료는 다시 보내지 않는다")
    void publishesOnlyFee() {
        fixture.addPendingRental(USER, "2026-12-19T15:20:28");

        confirm("P1");

        List<OutboxEvents.Saved> events = OutboxEvents.all(jdbc);
        assertThat(events).extracting(OutboxEvents.Saved::eventType).containsExactly("EV-RNT-02");
        var payload = events.getFirst().payload();
        assertThat(payload.path("userId").asString()).isEqualTo(USER);
        assertThat(payload.path("feeRevision").asInt()).isEqualTo(1);
        assertThat(payload.path("amount").asInt()).isEqualTo(1000);
        assertThat(payload.path("policyVersion").asString()).isEqualTo("P1");
        assertThat(payload.path("endedAt").asString()).isEqualTo("2026-12-19T15:20:28+09:00");
        assertThat(payload.path("isNoCharge").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("F-RNT-15, D-RNT-133 유예시간 안에 끝났으면 0원으로 확정하고 늦은 반납도 유예시간으로 다시 정한다")
    void confirmsZeroWithinGrace() {
        fixture.addPendingRental(USER, "2026-12-19T15:08:00");

        assertThat(confirm("P1").amount()).isZero();

        assertThat(fixture.row("SELECT is_late_return, fee_revision FROM rental"))
                .containsEntry("is_late_return", false)
                .containsEntry("fee_revision", 1);
        assertThat(OutboxEvents.ofType(jdbc, "EV-RNT-02")).hasSize(1);
    }

    @Test
    @DisplayName("F-RNT-15, D-RNT-182 하루 뒤에 끝났어도 도난 전환 예정 시각까지의 초과 시간으로 계산한다")
    void stopsAtTheftTime() {
        fixture.addPendingRental(USER, "2026-12-20T11:00:00");

        assertThat(confirm("P1").amount()).isEqualTo(8000);
    }

    @Test
    @DisplayName("F-RNT-15, F-RNT-07 A2 요금 없이 종료된 대여는 늦게 끝났어도 0원으로 확정한다")
    void confirmsNoChargeAsZero() {
        fixture.addPendingRental(USER, "2026-12-19T18:00:00");
        jdbc.sql("UPDATE rental SET is_no_charge = true, end_reason = 'ADMIN_CLOSED'")
                .update();

        assertThat(confirm("P1").amount()).isZero();

        assertThat(fixture.row("SELECT is_no_charge FROM rental_fee")).containsEntry("is_no_charge", true);
        assertThat(OutboxEvents.ofType(jdbc, "EV-RNT-02")
                        .getFirst()
                        .payload()
                        .path("isNoCharge")
                        .asBoolean())
                .isTrue();
    }

    @Test
    @DisplayName("F-RNT-15, F-RNT-27 탈퇴한 회원의 대여도 똑같이 확정하고 회원 번호만 비워 보낸다")
    void confirmsWithdrawnUser() {
        fixture.addPendingRental(null, "2026-12-19T15:20:28");

        assertThat(confirm("P1").amount()).isEqualTo(1000);

        assertThat(OutboxEvents.ofType(jdbc, "EV-RNT-02")
                        .getFirst()
                        .payload()
                        .path("userId")
                        .isNull())
                .isTrue();
    }

    @Test
    @DisplayName("F-RNT-15, D-RNT-221 대여가 끝난 뒤 시행된 버전도 이미 시행됐으면 고를 수 있다")
    void acceptsVersionEffectiveAfterEnd() {
        fixture.addPendingRental(USER, "2026-12-19T15:20:28");
        fixture.addPolicy("P2", "2026-12-24T09:00:00");

        assertThat(confirm("P2").policyVersion()).isEqualTo("P2");
    }

    @Test
    @DisplayName("API-RNT-20, D-RNT-221 모르는 버전, 시행 전 버전, 요금 항목이나 도난 기준이 빈 버전은 409로 거절하고 미확정으로 둔다")
    void rejectsUnusableVersion() {
        fixture.addPendingRental(USER, "2026-12-19T15:20:28");
        fixture.addPolicy("FUTURE", "2026-12-24T09:00:01");
        fixture.addPolicy("NO_FEE", "2026-12-01T00:00:00");
        jdbc.sql("""
                UPDATE policy_copy SET charge_unit_minutes = NULL, unit_fee = NULL, grace_minutes = NULL
                WHERE policy_version = 'NO_FEE'
                """).update();
        fixture.addPolicy("NO_THEFT", "2026-12-01T00:00:00");
        jdbc.sql("UPDATE policy_copy SET theft_hours = NULL WHERE policy_version = 'NO_THEFT'")
                .update();

        for (String version : List.of("UNKNOWN", "FUTURE", "NO_FEE", "NO_THEFT")) {
            assertRejected(command(version, false), RentalErrorCode.RNT_POLICY_VERSION_INVALID);
        }

        assertThat(fixture.row("SELECT policy_version, is_fee_pending, fee_revision FROM rental"))
                .containsEntry("policy_version", null)
                .containsEntry("is_fee_pending", true)
                .containsEntry("fee_revision", 0);
        assertThat(fixture.count("rental_fee")).isZero();
        assertThat(fixture.row("SELECT status FROM anomaly")).containsEntry("status", "OPEN");
        assertThat(OutboxEvents.all(jdbc)).isEmpty();
    }

    @Test
    @DisplayName("API-RNT-20, D-RNT-221 이미 확정한 건은 다른 버전이나 쓸 수 없는 버전을 지정해도 처음 결과를 주고 다시 알리지 않는다")
    void repeatsFirstResult() {
        fixture.addPendingRental(USER, "2026-12-19T15:20:28");
        fixture.addPolicy("P2", "2026-12-01T00:00:00");
        jdbc.sql("UPDATE policy_copy SET unit_fee = 5000 WHERE policy_version = 'P2'")
                .update();
        FirstFee first = confirm("P1");
        clock.moveTo(START.plus(Duration.ofHours(1)).toZonedDateTime());

        for (String version : List.of("P1", "P2", "UNKNOWN")) {
            FirstFee again = confirm(version);
            assertThat(again.policyVersion()).isEqualTo("P1");
            assertThat(again.amount()).isEqualTo(first.amount());
            assertThat(again.confirmedAt()).isAtSameInstantAs(START);
        }

        assertThat(fixture.count("rental_fee")).isEqualTo(1);
        assertThat(OutboxEvents.all(jdbc)).hasSize(1);
    }

    @Test
    @DisplayName("API-RNT-20 뒤에 요금이 정정됐어도 처음 확정한 결과를 준다")
    void repeatsFirstResultAfterCorrection() {
        fixture.addPendingRental(USER, "2026-12-19T15:20:28");
        confirm("P1");
        OffsetDateTime correctedAt = time("2026-12-24T10:00:00");
        jdbc.sql("""
                INSERT INTO rental_fee
                    (rental_id, revision, amount, end_reason, ended_at, correction_cause, confirmed_at)
                SELECT rental_id, 2, 0, end_reason, ended_at, 'REPORT_RETURN', ? FROM rental
                """).param(correctedAt).update();
        jdbc.sql("UPDATE rental SET fee_revision = 2").update();

        FirstFee again = confirm("P1");

        assertThat(again.amount()).isEqualTo(1000);
        assertThat(again.confirmedAt()).isAtSameInstantAs(START);
    }

    @Test
    @DisplayName("API-RNT-20 없는 이상 건이나 요금 항목 없음이 아닌 이상 건은 404로 거절한다")
    void rejectsUnknownAnomaly() {
        fixture.addAnomaly("A1", AnomalyType.GPS_TOO_FAR, RENTAL, "2026-12-19T15:00:00");

        for (String anomalyId : List.of("A1", "A2")) {
            ConfirmPendingFeeCommand command = ConfirmPendingFeeCommand.builder()
                    .anomalyId(anomalyId)
                    .adminId(ADMIN)
                    .isCentralMaster(false)
                    .policyVersion("P1")
                    .build();
            assertRejected(command, RentalErrorCode.RNT_ANOMALY_NOT_FOUND);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("R-RNT-13 운영 종료 전에는 지자체 MASTER만, 종료한 뒤에는 중앙 MASTER만 확정한다")
    void checksTenantEnded(boolean isEnded) {
        fixture.addPendingRental(USER, "2026-12-19T15:20:28");
        if (isEnded) {
            fixture.endTenant();
        }

        assertRejected(command("P1", !isEnded), RentalErrorCode.RNT_ACCESS_DENIED);
        assertThat(confirmPendingFee.execute(command("P1", isEnded)).amount()).isEqualTo(1000);
    }

    private FirstFee confirm(String policyVersion) {
        return confirmPendingFee.execute(command(policyVersion, false));
    }

    private void assertRejected(ConfirmPendingFeeCommand command, RentalErrorCode code) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> confirmPendingFee.execute(command))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    private static ConfirmPendingFeeCommand command(String policyVersion, boolean isCentralMaster) {
        return ConfirmPendingFeeCommand.builder()
                .anomalyId(ANOMALY)
                .adminId(ADMIN)
                .isCentralMaster(isCentralMaster)
                .policyVersion(policyVersion)
                .build();
    }
}
