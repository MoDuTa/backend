package com.moduta.billing.application.pass;

import static com.moduta.billing.BillingTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.pass.dto.ListMyPassesQuery;
import com.moduta.billing.application.pass.dto.MyPassCursor;
import com.moduta.billing.application.pass.dto.MyPassResult;
import com.moduta.billing.application.pass.dto.MyPassScope;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.core.testing.MovableClock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@BillingTest
class ListMyPassesTest {

    @Autowired
    ListMyPasses listMyPasses;

    @Autowired
    BillingFixture fixture;

    @Autowired
    MovableClock clock;

    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("F-BIL-03 기본 흐름 유효·사용 전·사용 불가·환불 중·승계 대기 다음에 지난 이용권을 최근 발급순으로 보여 준다")
    void sorts() {
        addPassesOfEveryStatus();

        assertThat(ids(MyPassScope.ALL, null))
                .containsExactly(
                        "VALID-2",
                        "VALID-1",
                        "UNUSED",
                        "STOPPED",
                        "REFUNDING",
                        "S1",
                        "S2",
                        "VOID",
                        "EXPIRED",
                        "REFUNDED");
        assertThat(ids(MyPassScope.HOLDING, null))
                .containsExactly("VALID-2", "VALID-1", "UNUSED", "STOPPED", "REFUNDING", "S1", "S2");
        assertThat(ids(MyPassScope.PAST, null)).containsExactly("VOID", "EXPIRED", "REFUNDED");
        assertThat(ids(MyPassScope.ALL, "001")).containsExactly("VALID-1", "EXPIRED");
        assertThat(ids(MyPassScope.ALL, "099")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 6, 7, 9, 10, 100})
    @DisplayName("API-BIL-03 쪽 크기와 관계없이 보유 중과 지난 이용권을 빠뜨리거나 겹치지 않고 이어서 준다")
    void pages(int size) {
        addPassesOfEveryStatus();
        List<String> seen = new ArrayList<>();
        @Nullable MyPassCursor after = null;
        do {
            PageSlice<MyPassResult, MyPassCursor> page =
                    listMyPasses.execute(query(MyPassScope.ALL, null, after, size));
            assertThat(page.items()).hasSizeLessThanOrEqualTo(size);
            page.items().forEach(pass -> seen.add(idOf(pass)));
            after = page.nextKey();
        } while (after != null);

        assertThat(seen)
                .containsExactly(
                        "VALID-2",
                        "VALID-1",
                        "UNUSED",
                        "STOPPED",
                        "REFUNDING",
                        "S1",
                        "S2",
                        "VOID",
                        "EXPIRED",
                        "REFUNDED");
    }

    @Test
    @DisplayName("API-BIL-03 쪽을 넘기는 사이 만료된 이용권은 첫 쪽을 조회한 때의 상태로 한 번만 주고, 환불 여부는 지금으로 판정한다")
    void keepsStatusAcrossPages() {
        addPassesOfEveryStatus();
        PageSlice<MyPassResult, MyPassCursor> first = listMyPasses.execute(query(MyPassScope.ALL, null, null, 1));
        assertThat(first.items()).extracting(ListMyPassesTest::idOf).containsExactly("VALID-2");

        clock.advance(Duration.ofHours(3));
        PageSlice<MyPassResult, MyPassCursor> second =
                listMyPasses.execute(query(MyPassScope.ALL, null, first.nextKey(), 1));
        assertThat(second.items()).singleElement().satisfies(pass -> {
            assertThat(pass.getPassId()).isEqualTo("VALID-1");
            assertThat(pass.getDisplayStatus()).isEqualTo("VALID");
            assertThat(pass.getRefundBlockReason()).isEqualTo("EXPIRED");
        });
        assertThat(listMyPasses
                        .execute(query(MyPassScope.ALL, null, second.nextKey(), 100))
                        .items())
                .extracting(ListMyPassesTest::idOf)
                .containsExactly("UNUSED", "STOPPED", "REFUNDING", "S1", "S2", "VOID", "EXPIRED", "REFUNDED");

        assertThat(ids(MyPassScope.PAST, null))
                .as("처음부터 다시 조회하면 지난 이용권이다")
                .containsExactly("VALID-2", "VALID-1", "VOID", "EXPIRED", "REFUNDED");
    }

    @Test
    @DisplayName("F-BIL-03 2단계 사용 전 이용권은 산 조건과 전액 환불 예상액을, 지자체 이름과 함께 보여 준다")
    void showsUnusedPass() {
        fixture.addTenant("001", "ACTIVE");
        addPaidPass("P1", "001", START.minusDays(7).plusSeconds(1), null);
        addPaidPass("P2", "002", START.minusDays(7), null);

        MyPassResult refundable = find("P1");
        assertThat(refundable.getEntryType()).isEqualTo("PASS");
        assertThat(refundable.getIssueType()).isEqualTo("PURCHASE");
        assertThat(refundable.getSuccessionId()).isNull();
        assertThat(refundable.getTenantName()).isEqualTo("가람시");
        assertThat(refundable.getProductName()).isEqualTo("30일권");
        assertThat(refundable.getPrice()).isEqualTo(30_000);
        assertThat(refundable.getRideMinutes()).isEqualTo(60);
        assertThat(refundable.getValidDays()).isEqualTo(30);
        assertThat(refundable.getStatus()).isEqualTo("ISSUED");
        assertThat(refundable.getDisplayStatus()).isEqualTo("UNUSED");
        assertThat(refundable.getDisplayReasons()).isEmpty();
        assertThat(refundable.getStartedAt()).isNull();
        assertThat(refundable.getExpiresAt()).isNull();
        assertThat(refundable.isRefundable()).isTrue();
        assertThat(refundable.getExpectedRefundAmount()).isEqualTo(30_000);
        assertThat(refundable.getRefundRule()).isEqualTo("FULL");
        assertThat(refundable.getRefundBlockReason()).isNull();
        assertThat(refundable.getLastRefund()).isNull();

        MyPassResult late = find("P2");
        // 상태를 받은 적이 없는 지자체는 이름을 비우고 제한으로 보이지 않는다
        assertThat(late.getTenantName()).isNull();
        assertThat(late.getDisplayStatus()).isEqualTo("UNUSED");
        assertThat(late.isRefundable()).isFalse();
        assertThat(late.getExpectedRefundAmount()).isNull();
        assertThat(late.getRefundRule()).isNull();
        assertThat(late.getRefundBlockReason()).isEqualTo("WINDOW_PASSED");
    }

    @Test
    @DisplayName("F-BIL-03 2단계 쓰던 이용권은 남은 일수로 예상액을 보이고, 요금이 확정되지 않은 대여가 있으면 환불 불가로 보인다")
    void showsUsedPass() {
        addPaidPass("P1", "001", START.minusDays(5), START.plusDays(10).plusHours(3));
        assertThat(find("P1").getExpectedRefundAmount()).isEqualTo(10_000);
        assertThat(find("P1").getRefundRule()).isEqualTo("PRORATED");
        assertThat(find("P1").getDisplayStatus()).isEqualTo("VALID");

        fixture.addUsage("RQ1", "P1", "U1", "001", "MARKED");
        assertThat(find("P1").getRefundBlockReason()).isEqualTo("IN_USE");

        jdbc.sql("DELETE FROM pass_usage").update();
        fixture.addUsage("RQ2", "P1", "U1", "001", "USED");
        assertThat(find("P1").getRefundBlockReason()).isEqualTo("IN_USE");

        jdbc.sql("""
                INSERT INTO rental_charge
                    (rental_id, user_id, tenant_id, applied_revision, amount, end_reason, first_applied_at)
                VALUES ('R-RQ2', 'U1', '001', 1, 0, 'RETURNED', now())
                """).update();
        assertThat(find("P1").isRefundable()).isTrue();
    }

    @Test
    @DisplayName("F-BIL-03 2단계 미납과 운영 제한은 사용 불가 사유로 보이고, 이미 끝난 이용권에는 붙이지 않는다")
    void showsRestrictions() {
        fixture.addTenant("001", "PAUSED");
        fixture.addPass("P1", "U1", "001");
        fixture.addPass("P2", "U1", "001", "ISSUED", START, START.minusDays(3));
        fixture.addPass("P3", "U1", "002", "REFUNDING", null, START.minusDays(1));
        assertThat(find("P1").getDisplayReasons()).containsExactly("TENANT_RESTRICTED");

        fixture.addArrears("A1", "U1", "003", 1_500);
        assertThat(find("P1").getDisplayStatus()).isEqualTo("UNAVAILABLE");
        assertThat(find("P1").getDisplayReasons()).containsExactly("ARREARS", "TENANT_RESTRICTED");
        assertThat(find("P2").getDisplayStatus()).isEqualTo("EXPIRED");
        assertThat(find("P2").getDisplayReasons()).isEmpty();
        assertThat(find("P3").getDisplayStatus()).isEqualTo("REFUNDING");
        assertThat(find("P3").getDisplayReasons()).isEmpty();
    }

    @Test
    @DisplayName("F-BIL-03 3단계·R-BIL-08 승계 대기와 승계 이용권은 0원이고 환불 불가로 보여 준다")
    void showsSuccession() {
        addSuccession("RQ1", "S1", "WAITING", START.minusHours(2));
        addSuccession("RQ2", "S2", "ISSUED", START.minusHours(1));
        jdbc.sql("""
                INSERT INTO pass
                    (pass_id, user_id, tenant_id, issue_type, succession_request_id, product_name, price, ride_minutes,
                     valid_days, is_expiry_fixed, issued_at, started_at, expires_at, valid_use_count, status)
                VALUES ('P1', 'U1', '001', 'SUCCESSION', 'RQ2', '옛 90일권', 0, 60, 90, true, :now, :startedAt,
                        :expiresAt, 0, 'ISSUED')
                """)
                .param("now", START)
                .param("startedAt", START.minusDays(10))
                .param("expiresAt", START.plusDays(80))
                .update();

        MyPassResult issued = find("P1");
        assertThat(issued.getEntryType()).isEqualTo("PASS");
        assertThat(issued.getSuccessionId()).isEqualTo("S2");
        assertThat(issued.getIssueType()).isEqualTo("SUCCESSION");
        assertThat(issued.getRefundBlockReason()).isEqualTo("SUCCESSION_PASS");

        MyPassResult waiting = find("S1");
        assertThat(waiting.getEntryType()).isEqualTo("SUCCESSION_WAITING");
        assertThat(waiting.getPassId()).isNull();
        assertThat(waiting.getStatus()).isNull();
        assertThat(waiting.getDisplayStatus()).isEqualTo("SUCCESSION_WAITING");
        assertThat(waiting.getProductName()).isEqualTo("옛 90일권");
        assertThat(waiting.getPrice()).isZero();
        assertThat(waiting.getIssuedAt()).isNull();
        assertThat(waiting.getExpiresAt()).isEqualTo(START.plusDays(80));
        assertThat(waiting.isRefundable()).isFalse();
        assertThat(waiting.getRefundBlockReason()).isEqualTo("SUCCESSION_PASS");
    }

    @Test
    @DisplayName("API-BIL-03 환불을 여러 번 시도했으면 가장 최근 시도만 보여 준다")
    void showsLastRefund() {
        addPaidPass("P1", "001", START.minusDays(2), null);
        addRefund("F1", "P1", "REJECTED", START.minusHours(5), null, null);
        addRefund("F2", "P1", "COMPLETED", START.minusHours(3), 20_000, 10_000);

        assertThat(find("P1").getLastRefund())
                .usingRecursiveComparison()
                .isEqualTo(MyPassResult.LastRefund.builder()
                        .refundAttemptId("F2")
                        .status("COMPLETED")
                        .amount(30_000)
                        .refundRule("FULL")
                        .cardCancelAmount(20_000)
                        .mileageRestoreAmount(10_000)
                        .build());
    }

    @Test
    @DisplayName("API-BIL-03 다른 회원의 이용권과 승계 대기는 보이지 않는다")
    void hidesOthers() {
        fixture.addPass("P1", "U2", "001");
        fixture.addPass("P2", "U2", "002", "ISSUED", START, START.minusDays(3));
        addSuccession("RQ1", "S1", "WAITING", START);
        jdbc.sql("UPDATE succession_request SET user_id = 'U2'").update();

        assertThat(ids(MyPassScope.ALL, null)).isEmpty();
    }

    /** 이용권 번호가 곧 화면 상태다. 지자체마다 보유 중인 이용권은 하나다. */
    private void addPassesOfEveryStatus() {
        fixture.addTenant("004", "PAUSED");
        fixture.addPass("VALID-1", "U1", "001", "ISSUED", START.plusHours(2), START.minusDays(3));
        fixture.addPass("VALID-2", "U1", "002", "ISSUED", START.plusHours(1), START.minusDays(2));
        fixture.addPass("UNUSED", "U1", "003", "ISSUED", null, START.minusDays(1));
        fixture.addPass("STOPPED", "U1", "004", "ISSUED", null, START.minusHours(1));
        fixture.addPass("REFUNDING", "U1", "005", "REFUNDING", null, START.minusMinutes(1));
        addSuccession("RQ1", "S1", "WAITING", START.minusHours(9));
        addSuccession("RQ2", "S2", "WAITING", START.minusHours(8));
        fixture.addPass("EXPIRED", "U1", "001", "ISSUED", START.minusDays(4), START.minusDays(6));
        fixture.addPass("REFUNDED", "U1", "002", "REFUNDED", null, START.minusDays(7));
        fixture.addPass("VOID", "U1", "003", "VOID", null, START.minusDays(5));
    }

    /** 결제 성공 시각에 발급한 30일권. 만료 시각이 있으면 한 번 쓴 이용권이다. */
    private void addPaidPass(
            String passId, String tenantId, OffsetDateTime paidAt, @Nullable OffsetDateTime expiresAt) {
        fixture.addPass(passId, "U1", tenantId, "ISSUED", expiresAt, paidAt);
        jdbc.sql("""
                UPDATE pass
                SET product_name = '30일권', price = 30000, valid_days = 30, refund_window_days = 7,
                    partial_refund = 'PRORATED', payment_id = 'PAY-' || pass_id, payment_item_id = 'ITEM-' || pass_id,
                    paid_at = issued_at
                WHERE pass_id = ?
                """).param(passId).update();
    }

    private void addSuccession(String requestId, String successionId, String state, OffsetDateTime receivedAt) {
        jdbc.sql("""
                INSERT INTO succession_request
                    (request_id, user_id, tenant_id, source_system_id, source_pass_id, content_hash, product_name,
                     is_used, ride_minutes, valid_days, source_started_at, source_expires_at, source_status, outcome,
                     succession_id, initial_state, current_state, received_at, issued_at)
                VALUES (:requestId, 'U1', '005', 'OLD', :requestId, 'H', '옛 90일권', true, 60, 90, :startedAt,
                        :expiresAt, 'ACTIVE', 'STORED', :successionId, :state, :state, :receivedAt,
                        CASE WHEN :state = 'ISSUED' THEN :receivedAt END)
                """)
                .param("requestId", requestId)
                .param("successionId", successionId)
                .param("state", state)
                .param("startedAt", START.minusDays(10))
                .param("expiresAt", START.plusDays(80))
                .param("receivedAt", receivedAt)
                .update();
    }

    private void addRefund(
            String refundAttemptId,
            String passId,
            String status,
            OffsetDateTime requestedAt,
            @Nullable Integer cardCancelAmount,
            @Nullable Integer mileageRestoreAmount) {
        jdbc.sql("""
                INSERT INTO pass_refund
                    (refund_attempt_id, pass_id, user_id, tenant_id, request_key, payment_id, payment_item_id, amount,
                     refund_rule, status, card_cancel_amount, mileage_restore_amount, fail_reason, requested_at, closed_at)
                VALUES (:id, :passId, 'U1', '001', :id, 'PAY-P1', 'ITEM-P1', 30000, 'FULL', :status, :cardCancelAmount,
                        :mileageRestoreAmount, CASE WHEN :status = 'REJECTED' THEN 'REFUND_FAILED' END, :requestedAt,
                        :requestedAt)
                """)
                .param("id", refundAttemptId)
                .param("passId", passId)
                .param("status", status)
                .param("cardCancelAmount", cardCancelAmount)
                .param("mileageRestoreAmount", mileageRestoreAmount)
                .param("requestedAt", requestedAt)
                .update();
    }

    private MyPassResult find(String id) {
        return listMyPasses.execute(query(MyPassScope.ALL, null, null, 100)).items().stream()
                .filter(pass -> idOf(pass).equals(id))
                .findFirst()
                .orElseThrow();
    }

    private List<String> ids(MyPassScope scope, @Nullable String tenantId) {
        return listMyPasses.execute(query(scope, tenantId, null, 100)).items().stream()
                .map(ListMyPassesTest::idOf)
                .toList();
    }

    private static String idOf(MyPassResult pass) {
        return pass.getPassId() != null ? pass.getPassId() : String.valueOf(pass.getSuccessionId());
    }

    private static ListMyPassesQuery query(
            MyPassScope scope, @Nullable String tenantId, @Nullable MyPassCursor after, int size) {
        return ListMyPassesQuery.builder()
                .userId("U1")
                .tenantId(tenantId)
                .scope(scope)
                .after(after)
                .size(size)
                .build();
    }
}
