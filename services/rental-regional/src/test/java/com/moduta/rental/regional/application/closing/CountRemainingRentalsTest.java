package com.moduta.rental.regional.application.closing;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.tenantEvent;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.rental.regional.application.closing.dto.CountRemainingRentalsResult;
import com.moduta.rental.regional.application.copy.ApplyTenantStatus;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.port.TenantPort;
import com.moduta.rental.regional.domain.copy.TenantStatusUpdate;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@CopyTest
class CountRemainingRentalsTest {

    private static final long END_NO = 42;

    @Autowired
    CountRemainingRentals countRemainingRentals;

    @Autowired
    ApplyTenantStatus applyTenantStatus;

    @Autowired
    TenantPort tenantPort;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    @Test
    @DisplayName("F-RNT-29 종료를 반영했고 남은 대여가 없으면 0이다. tenant에 되묻지 않는다")
    void countsZero() {
        end();
        settled("001-R1", "001-000001");

        CountRemainingRentalsResult result = countRemainingRentals.execute(END_NO);

        assertThat(result.tenantId()).isEqualTo("001");
        assertThat(result.appliedNo()).isEqualTo(END_NO);
        assertThat(result.isEndReflected()).isTrue();
        assertThat(result.remainingCount()).isZero();
        assertThat(result.countedAt()).isAtSameInstantAs(START);
        verify(tenantPort, never()).getStatus(any());
    }

    @Test
    @DisplayName("F-RNT-29 끝내지 못한 요청과 대여를 조건마다 센다")
    void countsEachCondition() {
        end();
        pendingRequest("001-Q1", "001-000001");
        fixture.addRental("001-R2", "001-000002", "U2", "RIDING");
        fixture.addRental("001-R3", "001-000003", "U3", "OVERDUE");
        settled("001-R4", "001-000004");
        report("001-R4");
        // 요금 항목이 없어 확정을 미룬 대여
        fixture.addRental("001-R5", "001-000005", "U5", "ENDED");
        run("UPDATE rental SET is_fee_pending = true WHERE rental_id = '001-R5'");
        // 0원 정정을 billing이 아직 처리하지 않은 대여
        settled("001-R6", "001-000006");
        fee("001-R6", 2, 0, null);
        settled("001-R7", "001-000007");
        convertToTheft("001-R7");

        assertThat(count()).isEqualTo(7);
    }

    @Test
    @DisplayName("F-RNT-29 여러 조건에 걸린 대여도 한 번만 센다")
    void countsOnce() {
        end();
        fixture.addRental("001-R1", "001-000001", "U1", "ENDED");
        fee("001-R1", 1, 1000, null);
        fee("001-R1", 2, 0, null);
        convertToTheft("001-R1");
        report("001-R1");

        assertThat(count()).isOne();
    }

    @Test
    @DisplayName("D-RNT-74 billing이 최종 거절했거나 더 큰 차수로 닫힌 요금은 남은 대여가 아니다")
    void ignoresClosedFees() {
        end();
        fixture.addRental("001-R1", "001-000001", "U1", "ENDED");
        run("UPDATE rental SET fee_revision = 3 WHERE rental_id = '001-R1'");
        fee("001-R1", 1, 1000, "SUPERSEDED");
        fee("001-R1", 2, 500, "APPLIED");
        fee("001-R1", 3, 0, "REJECTED");

        assertThat(count()).isZero();
    }

    @Test
    @DisplayName("F-RNT-29 도난 전환 뒤 7일까지 세고, 7일이 지나거나 반납으로 정정되면 세지 않는다")
    void countsTheftForSevenDays() {
        end();
        settled("001-R1", "001-000001");
        convertToTheft("001-R1");

        clock.advance(Duration.ofDays(7));
        assertThat(count()).isOne();
        clock.advance(Duration.ofSeconds(1));
        assertThat(count()).isZero();

        clock.moveTo(START.toZonedDateTime());
        run("UPDATE rental SET end_reason = 'RETURNED' WHERE rental_id = '001-R1'");
        assertThat(count()).isZero();
    }

    @Test
    @DisplayName("F-RNT-29 종료 예정만 받았으면 최신 변경 번호가 커도 세지 않고, 답한 뒤 tenant와 맞춰 다음에는 센다")
    void syncsWhenEndIsNotReflected() {
        applyTenantStatus.execute(tenantEvent("APPLY", 40, 40, "ACTIVE", null));
        applyTenantStatus.execute(
                tenantEvent("SCHEDULE", END_NO, 40, "ACTIVE", CopyTestConfig.stopAt(END_NO, "ENDED", START)));
        when(tenantPort.getStatus(null)).thenReturn(ended());

        CountRemainingRentalsResult result = countRemainingRentals.execute(END_NO);

        assertThat(result.appliedNo()).isEqualTo(40);
        assertThat(result.isEndReflected()).isFalse();
        assertThat(result.remainingCount()).isNull();
        await().untilAsserted(
                        () -> assertThat(countRemainingRentals.execute(END_NO).remainingCount())
                                .isZero());
    }

    @Test
    @DisplayName("F-RNT-29 사본이 없으면 적용 번호 없이 '반영 전'으로 답하고, tenant가 응답하지 않아도 답은 그대로다")
    void answersWithoutCopy() {
        when(tenantPort.getStatus(null)).thenThrow(new IllegalStateException("응답 없음"));

        CountRemainingRentalsResult result = countRemainingRentals.execute(END_NO);

        assertThat(result.appliedNo()).isNull();
        assertThat(result.isEndReflected()).isFalse();
        assertThat(result.remainingCount()).isNull();
        verify(tenantPort, timeout(5000)).getStatus(null);
    }

    private Integer count() {
        return countRemainingRentals.execute(END_NO).remainingCount();
    }

    private void end() {
        applyTenantStatus.execute(tenantEvent("APPLY", END_NO, END_NO, "ENDED", null));
    }

    private static TenantStatusUpdate ended() {
        return TenantStatusUpdate.fromSource(
                END_NO, TenantStatusUpdate.applied(END_NO, "ENDED", START, false), null, null);
    }

    /** 요금까지 billing에 반영된 대여 */
    private void settled(String rentalId, String bikeNo) {
        fixture.addRental(rentalId, bikeNo, "U" + bikeNo, "ENDED");
        run("UPDATE rental SET fee_revision = 1 WHERE rental_id = '%s'".formatted(rentalId));
        fee(rentalId, 1, 1000, "APPLIED");
    }

    private void fee(String rentalId, int revision, int amount, String billingResult) {
        fixture.jdbc()
                .sql("""
                        INSERT INTO rental_fee
                            (rental_id, revision, amount, end_reason, ended_at, correction_cause, confirmed_at,
                             billing_result, reject_reason, result_at)
                        VALUES (:rentalId, :revision, :amount, 'RETURNED', :now, :cause, :now, :result, :reason,
                                :resultAt)
                        """)
                .param("rentalId", rentalId)
                .param("revision", revision)
                .param("amount", amount)
                .param("cause", revision == 1 ? null : "REPORT_NO_CHARGE")
                .param("now", START)
                .param("result", billingResult)
                .param("reason", "REJECTED".equals(billingResult) ? "FEE_FINALIZED" : null)
                .param("resultAt", billingResult == null ? null : START)
                .update();
    }

    private void convertToTheft(String rentalId) {
        fixture.jdbc().sql("""
                        UPDATE rental SET end_reason = 'THEFT_CONVERTED', theft_converted_at = :now, ended_at = :now,
                               fee_revision = 1
                        WHERE rental_id = :rentalId
                        """).param("now", START).param("rentalId", rentalId).update();
    }

    private void pendingRequest(String requestId, String bikeNo) {
        fixture.addRental(requestId, bikeNo, "U1", "RIDING");
        run("DELETE FROM rental WHERE rental_id = '%s'".formatted(requestId));
        run("""
                UPDATE rent_request SET status = 'PENDING_UNLOCK', decided_at = NULL, decision_basis = NULL
                WHERE rent_request_id = '%s'
                """.formatted(requestId));
    }

    private void report(String targetId) {
        run("""
                INSERT INTO user_report (report_id, report_type, target_type, target_id, reported_at)
                VALUES ('R-%1$s', 'UNLOCK_FAIL', 'RENTAL', '%1$s', now())
                """.formatted(targetId));
    }

    private void run(String sql) {
        assertThat(fixture.jdbc().sql(sql).update()).isOne();
    }
}
