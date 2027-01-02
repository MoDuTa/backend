package com.moduta.rental.regional.application.anomaly;

import static com.moduta.rental.regional.application.anomaly.ExceptionFixture.ADMIN;
import static com.moduta.rental.regional.application.anomaly.ExceptionFixture.ANOMALY;
import static com.moduta.rental.regional.application.anomaly.ExceptionFixture.USER;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.rental.regional.application.anomaly.dto.CloseAnomalyCommand;
import com.moduta.rental.regional.application.anomaly.dto.CloseAnomalyResult;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.anomaly.AnomalyType;
import com.moduta.rental.regional.domain.anomaly.ExceptionStatus;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@CopyTest
class CloseAnomalyTest {

    private static final String OTHER = "0193d4e7-1da0-7fa4-a501-f4c7b1632051";

    @Autowired
    CloseAnomaly closeAnomaly;

    @Autowired
    JdbcClient jdbc;

    ExceptionFixture fixture;

    @BeforeEach
    void setUp() {
        fixture = new ExceptionFixture(jdbc);
        fixture.addAnomaly(OTHER, AnomalyType.GPS_TOO_FAR, null, "2026-12-19T15:00:00");
    }

    @Test
    @DisplayName("F-RNT-15 확인 후 닫기: 처리자, 시각, 확인 메모를 남기고 닫는다")
    void closes() {
        CloseAnomalyResult result = closeAnomaly.execute(command(OTHER, false, "현장 확인함"));

        assertThat(result.anomalyId()).isEqualTo(OTHER);
        assertThat(result.status()).isEqualTo(ExceptionStatus.CLOSED);
        assertThat(result.closedBy()).isEqualTo(ADMIN);
        assertThat(result.closedAt()).isAtSameInstantAs(START);
        assertThat(fixture.row("SELECT status, closed_by, close_memo FROM anomaly"))
                .containsEntry("status", "CLOSED")
                .containsEntry("closed_by", ADMIN)
                .containsEntry("close_memo", "현장 확인함");
    }

    @Test
    @DisplayName("API-RNT-19 메모 없이도 닫는다")
    void closesWithoutMemo() {
        closeAnomaly.execute(command(OTHER, false, null));

        assertThat(fixture.row("SELECT status, close_memo FROM anomaly"))
                .containsEntry("status", "CLOSED")
                .containsEntry("close_memo", null);
    }

    @Test
    @DisplayName("API-RNT-19 이미 닫힌 건은 409로 거절하고 처음 처리자를 바꾸지 않는다")
    void rejectsClosed() {
        jdbc.sql("UPDATE anomaly SET status = 'CLOSED', closed_by = 'SYSTEM', closed_at = now()")
                .update();

        assertRejected(command(OTHER, false, null), RentalErrorCode.RNT_ANOMALY_ALREADY_CLOSED);

        assertThat(fixture.row("SELECT closed_by FROM anomaly")).containsEntry("closed_by", "SYSTEM");
    }

    @Test
    @DisplayName("API-RNT-19, D-RNT-141 요금 항목 없음 건은 닫지 못하고 요금 미확정으로 남는다")
    void rejectsNoFeeItems() {
        fixture.addPendingRental(USER, "2026-12-19T15:20:28");

        assertRejected(command(ANOMALY, false, null), RentalErrorCode.RNT_ANOMALY_NOT_CLOSABLE);

        assertThat(fixture.row("SELECT status FROM anomaly WHERE anomaly_id = '" + ANOMALY + "'"))
                .containsEntry("status", "OPEN");
        assertThat(fixture.row("SELECT is_fee_pending FROM rental")).containsEntry("is_fee_pending", true);
    }

    @Test
    @DisplayName("API-RNT-19 없는 이상 건은 404로 거절한다")
    void rejectsUnknown() {
        assertRejected(command("NONE", false, null), RentalErrorCode.RNT_ANOMALY_NOT_FOUND);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("R-RNT-13 운영 종료 전에는 지자체 관리자만, 종료한 뒤에는 중앙 MASTER만 닫는다")
    void checksTenantEnded(boolean isEnded) {
        if (isEnded) {
            fixture.endTenant();
        }

        assertRejected(command(OTHER, !isEnded, null), RentalErrorCode.RNT_ACCESS_DENIED);
        assertThat(closeAnomaly.execute(command(OTHER, isEnded, null)).status()).isEqualTo(ExceptionStatus.CLOSED);
    }

    @RepeatedTest(5)
    @DisplayName("API-RNT-19 두 관리자가 함께 닫으면 한 명만 닫고 다른 한 명은 409를 받는다")
    void closesOnce() {
        var outcomes = ConcurrentCalls.twice(() -> closeAnomaly.execute(command(OTHER, false, null)));

        assertThat(outcomes)
                .extracting(ConcurrentCalls.Outcome::error)
                .filteredOn(error -> error != null)
                .singleElement()
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_ANOMALY_ALREADY_CLOSED));
    }

    private void assertRejected(CloseAnomalyCommand command, RentalErrorCode code) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> closeAnomaly.execute(command))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    private static CloseAnomalyCommand command(String anomalyId, boolean isCentralMaster, @Nullable String memo) {
        return CloseAnomalyCommand.builder()
                .anomalyId(anomalyId)
                .adminId(ADMIN)
                .isCentralMaster(isCentralMaster)
                .memo(memo)
                .build();
    }
}
