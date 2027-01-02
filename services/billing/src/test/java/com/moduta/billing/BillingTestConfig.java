package com.moduta.billing;

import com.moduta.common.core.testing.MovableClock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.junit.jupiter.SpringExtension;

/** 청구 시험이 함께 쓰는 시계와 자료 */
@TestConfiguration(proxyBeanMethods = false)
public class BillingTestConfig {

    public static final OffsetDateTime START = OffsetDateTime.parse("2026-12-24T09:00:00+09:00");

    @Bean
    @Primary
    MovableClock movableClock() {
        return MovableClock.at("2026-12-24T09:00:00");
    }

    @Bean
    BillingFixture billingFixture(JdbcClient jdbc) {
        return new BillingFixture(jdbc);
    }

    /** 시험들이 한 시계를 함께 쓰므로, 앞 시험이 옮긴 시각이 남지 않게 한다. */
    static class ClockReset implements BeforeEachCallback {
        @Override
        public void beforeEach(ExtensionContext context) {
            SpringExtension.getApplicationContext(context)
                    .getBean(MovableClock.class)
                    .moveTo(START.toZonedDateTime());
        }
    }

    public record BillingFixture(JdbcClient jdbc) {

        /** 쓰기 시작하지 않은 이용권 */
        public void addPass(String passId, String userId, String tenantId) {
            addPass(passId, userId, tenantId, "ISSUED", null, START.minusDays(1));
        }

        /** 1회 60분짜리 구매 이용권. 만료 시각이 있으면 한 번 쓴 이용권이다. */
        public void addPass(
                String passId,
                String userId,
                String tenantId,
                String status,
                @Nullable OffsetDateTime expiresAt,
                OffsetDateTime issuedAt) {
            jdbc.sql("""
                    INSERT INTO purchase_order
                        (order_id, user_id, tenant_id, request_key, product_id, product_name, policy_version,
                         confirmed_change_seq, price, ride_minutes, valid_days, refund_window_days, partial_refund,
                         status, requested_at, closed_at)
                    VALUES (:orderId, :userId, :tenantId, :orderId, 'DAY', '1일권', 'P1', 1, 1000, 60, 1, 7, 'NONE',
                            'COMPLETED', :issuedAt, :issuedAt)
                    """)
                    .param("orderId", "O-" + passId)
                    .param("userId", userId)
                    .param("tenantId", tenantId)
                    .param("issuedAt", issuedAt)
                    .update();
            jdbc.sql("""
                    INSERT INTO pass
                        (pass_id, user_id, tenant_id, issue_type, order_id, product_name, price, ride_minutes,
                         valid_days, issued_at, started_at, expires_at, valid_use_count, status, ended_at)
                    VALUES (:passId, :userId, :tenantId, 'PURCHASE', :orderId, '1일권', 1000, 60, 1, :issuedAt,
                            :startedAt, :expiresAt, :useCount, :status, :endedAt)
                    """)
                    .param("passId", passId)
                    .param("userId", userId)
                    .param("tenantId", tenantId)
                    .param("orderId", "O-" + passId)
                    .param("issuedAt", issuedAt)
                    .param("startedAt", expiresAt == null ? null : expiresAt.minusDays(1))
                    .param("expiresAt", expiresAt)
                    .param("useCount", expiresAt == null ? 0 : 1)
                    .param("status", status)
                    .param("endedAt", status.equals("REFUNDED") || status.equals("VOID") ? START : null)
                    .update();
        }

        /** 이용권이 이미 있는 회원의 사용 기록. 확정된 기록은 대여 번호가 {@code R-요청 번호}다. */
        public void addUsage(String rentRequestId, String passId, String userId, String tenantId, String status) {
            boolean isUsed = status.equals("USED");
            jdbc.sql("""
                    INSERT INTO pass_usage
                        (rent_request_id, pass_id, user_id, tenant_id, status, rental_id, ride_started_at, marked_at)
                    VALUES (:id, :passId, :userId, :tenantId, :status, :rentalId, :startedAt, :markedAt)
                    """)
                    .param("id", rentRequestId)
                    .param("passId", passId)
                    .param("userId", userId)
                    .param("tenantId", tenantId)
                    .param("status", status)
                    .param("rentalId", isUsed ? "R-" + rentRequestId : null)
                    .param("startedAt", isUsed ? START : null)
                    .param("markedAt", START)
                    .update();
        }

        public void addArrears(String arrearsId, String userId, String tenantId, int amount) {
            jdbc.sql("""
                    INSERT INTO member (user_id, unpaid_count) VALUES (?, 1)
                    ON CONFLICT (user_id) DO UPDATE SET unpaid_count = member.unpaid_count + 1
                    """).param(userId).update();
            jdbc.sql("""
                    INSERT INTO rental_charge
                        (rental_id, user_id, tenant_id, applied_revision, amount, end_reason, first_applied_at)
                    VALUES (:id, :userId, :tenantId, 1, :amount, 'RETURNED', :now)
                    """)
                    .param("id", arrearsId)
                    .param("userId", userId)
                    .param("tenantId", tenantId)
                    .param("amount", amount)
                    .param("now", START)
                    .update();
            jdbc.sql("""
                    INSERT INTO arrears (arrears_id, rental_id, user_id, tenant_id, reason, occurred_at, initial_amount, amount)
                    VALUES (:id, :id, :userId, :tenantId, 'OVERTIME', :now, :amount, :amount)
                    """)
                    .param("id", arrearsId)
                    .param("userId", userId)
                    .param("tenantId", tenantId)
                    .param("now", START)
                    .param("amount", amount)
                    .update();
        }

        public void addWithdrawalLock(String userId, String requestId, String status) {
            jdbc.sql("""
                    INSERT INTO withdrawal_lock (user_id, withdrawal_request_id, status, accepted_at, closed_at)
                    VALUES (:userId, :requestId, :status, :now, CASE WHEN :status <> 'PROCESSING' THEN :now END)
                    """)
                    .param("userId", userId)
                    .param("requestId", requestId)
                    .param("status", status)
                    .param("now", START)
                    .update();
        }

        /** 이름이 가람시인 지자체. 운영 상태는 {@code START}보다 한 달 앞서 적용됐다. */
        public void addTenant(String tenantId, String status) {
            jdbc.sql("""
                    INSERT INTO tenant_snapshot
                        (tenant_id, tenant_name, info_change_no, current_status, is_purchase_allowed, applied_no,
                         applied_at, latest_change_no)
                    VALUES (:tenantId, '가람시', 1, :status, :status = 'ACTIVE', 3, :appliedAt, 3)
                    """)
                    .param("tenantId", tenantId)
                    .param("status", status)
                    .param("appliedAt", START.minusMonths(1))
                    .update();
        }

        /** 아직 확정되지 않은 다음 운영 상태 */
        public void schedule(String tenantId, String status, OffsetDateTime scheduledAt) {
            jdbc.sql("""
                    UPDATE tenant_snapshot
                    SET reservation_no = 4, scheduled_status = :status, scheduled_at = :scheduledAt,
                        is_scheduled_purchase_allowed = (:status = 'ACTIVE'), latest_change_no = 4
                    WHERE tenant_id = :tenantId
                    """)
                    .param("tenantId", tenantId)
                    .param("status", status)
                    .param("scheduledAt", scheduledAt)
                    .update();
        }

        /** 30일권 하나를 파는 정책 버전. 변경 순서가 클수록 늦게 시행됐다. */
        public void addPolicy(String tenantId, long changeSeq, int price, boolean isOnSale) {
            String version = "V" + changeSeq;
            jdbc.sql("""
                    INSERT INTO policy_copy
                        (tenant_id, policy_version, change_seq, effective_at, refund_window_days, partial_refund)
                    VALUES (:tenantId, :version, :changeSeq, :effectiveAt, 7, 'PRORATED')
                    """)
                    .param("tenantId", tenantId)
                    .param("version", version)
                    .param("changeSeq", changeSeq)
                    .param("effectiveAt", START.minusDays(100).plusDays(changeSeq))
                    .update();
            jdbc.sql("""
                    INSERT INTO pass_product
                        (tenant_id, policy_version, product_id, product_name, price, ride_minutes, valid_days, is_on_sale)
                    VALUES (:tenantId, :version, 'PASS_30D', '30일권', :price, 60, 30, :isOnSale)
                    """)
                    .param("tenantId", tenantId)
                    .param("version", version)
                    .param("price", price)
                    .param("isOnSale", isOnSale)
                    .update();
        }

        /** 30일권 3만 원의 결제 대기 주문. 요청 고유값은 {@code K-주문 번호}다. */
        public void addPendingOrder(
                String orderId, String userId, String tenantId, @Nullable String paymentId, boolean isDelayGuided) {
            jdbc.sql("INSERT INTO member (user_id) VALUES (?) ON CONFLICT DO NOTHING")
                    .param(userId)
                    .update();
            jdbc.sql("""
                    INSERT INTO purchase_order
                        (order_id, user_id, tenant_id, request_key, product_id, product_name, policy_version,
                         confirmed_change_seq, price, ride_minutes, valid_days, refund_window_days, partial_refund,
                         status, payment_id, is_delay_guided, requested_at, next_check_at)
                    VALUES (:orderId, :userId, :tenantId, 'K-' || :orderId, 'PASS_30D', '30일권', 'V12', 12, 30000, 60,
                            30, 7, 'PRORATED', 'PENDING', :paymentId, :isDelayGuided, :now, :now)
                    """)
                    .param("orderId", orderId)
                    .param("userId", userId)
                    .param("tenantId", tenantId)
                    .param("paymentId", paymentId)
                    .param("isDelayGuided", isDelayGuided)
                    .param("now", START)
                    .update();
        }

        /** 등록해 둔 미납을 담아 결제를 확인 중인 요청. 요청 고유값은 {@code K-요청 번호}다. */
        public void addArrearsPayment(
                String requestId,
                String userId,
                String tenantId,
                @Nullable String paymentId,
                boolean isDelayGuided,
                String... arrearsIds) {
            jdbc.sql("""
                    INSERT INTO arrears_payment
                        (request_id, user_id, tenant_id, request_key, total_amount, status, payment_id, is_delay_guided,
                         requested_at, next_check_at)
                    VALUES (:requestId, :userId, :tenantId, 'K-' || :requestId,
                            (SELECT sum(amount) FROM arrears WHERE arrears_id IN (:arrearsIds)), 'CHECKING', :paymentId,
                            :isDelayGuided, :now, :now)
                    """)
                    .param("requestId", requestId)
                    .param("userId", userId)
                    .param("tenantId", tenantId)
                    .param("arrearsIds", List.of(arrearsIds))
                    .param("paymentId", paymentId)
                    .param("isDelayGuided", isDelayGuided)
                    .param("now", START)
                    .update();
            for (int index = 0; index < arrearsIds.length; index++) {
                jdbc.sql("""
                        INSERT INTO arrears_payment_item (request_id, arrears_id, item_seq, amount)
                        SELECT ?, arrears_id, ?, amount FROM arrears WHERE arrears_id = ?
                        """)
                        .param(requestId)
                        .param(index + 1)
                        .param(arrearsIds[index])
                        .update();
                jdbc.sql("UPDATE arrears SET active_request_id = ? WHERE arrears_id = ?")
                        .param(requestId)
                        .param(arrearsIds[index])
                        .update();
            }
        }

        /**
         * 하루 전에 결제한 30일권 3만 원. 결제 뒤 7일 안에 쓰지 않았으면 전액을, 쓰기 시작했으면 남은 일수만큼 돌려받는다. 결제와 항목 번호는
         * {@code PAY-이용권 번호}와 {@code ITEM-이용권 번호}다.
         *
         * @param expiresAt 있으면 한 번 쓴 이용권이다
         */
        public void addPaidPass(String passId, String userId, String tenantId, @Nullable OffsetDateTime expiresAt) {
            addPass(passId, userId, tenantId, "ISSUED", expiresAt, START.minusDays(1));
            jdbc.sql("""
                    UPDATE pass
                    SET product_name = '30일권', price = 30000, valid_days = 30, refund_window_days = 7,
                        partial_refund = 'PRORATED', payment_id = 'PAY-' || pass_id, payment_item_id = 'ITEM-' || pass_id,
                        paid_at = issued_at, started_at = expires_at - interval '30 days'
                    WHERE pass_id = ?
                    """).param(passId).update();
            jdbc.sql("INSERT INTO member (user_id) VALUES (?) ON CONFLICT DO NOTHING")
                    .param(userId)
                    .update();
        }

        /** 결제한 이용권을 환불 중으로 바꾸고, {@code START}에 신청해 결과를 모르는 전액 환불을 만든다. */
        public void addCheckingRefund(
                String refundAttemptId, String passId, int checkCount, @Nullable OffsetDateTime nextCheckAt) {
            jdbc.sql("UPDATE pass SET status = 'REFUNDING' WHERE pass_id = ?")
                    .param(passId)
                    .update();
            jdbc.sql("""
                    INSERT INTO pass_refund
                        (refund_attempt_id, pass_id, user_id, tenant_id, request_key, payment_id, payment_item_id, amount,
                         refund_rule, status, requested_at, check_count, next_check_at)
                    SELECT :id, pass_id, user_id, tenant_id, 'K-' || :id, payment_id, payment_item_id, price, 'FULL',
                           'CHECKING', :now, :checkCount, :nextCheckAt
                    FROM pass WHERE pass_id = :passId
                    """)
                    .param("id", refundAttemptId)
                    .param("passId", passId)
                    .param("now", START)
                    .param("checkCount", checkCount)
                    .param("nextCheckAt", nextCheckAt)
                    .update();
        }

        /** 이용권이 이미 있는 회원의 전액 환불 요청 */
        public void addPassRefund(String refundAttemptId, String passId, String status) {
            jdbc.sql("""
                    INSERT INTO pass_refund
                        (refund_attempt_id, pass_id, user_id, tenant_id, request_key, payment_id, payment_item_id, amount,
                         refund_rule, status, card_cancel_amount, mileage_restore_amount, requested_at, closed_at)
                    SELECT :id, pass_id, user_id, tenant_id, 'K-' || :id, 'PAY-' || :id, 'ITEM-' || :id, price, 'FULL',
                           :status, price, 0, :now, CASE WHEN :status <> 'CHECKING' THEN :now END
                    FROM pass WHERE pass_id = :passId
                    """)
                    .param("id", refundAttemptId)
                    .param("passId", passId)
                    .param("status", status)
                    .param("now", START)
                    .update();
        }

        /** 등록해 둔 미납을 납부한 뒤 100원 감액한 정정. {@code FIXED}가 아니면 100원을 돌려주는 차액 환불이 있다. */
        public void addCorrection(String arrearsId, String status) {
            jdbc.sql("""
                    UPDATE arrears
                    SET status = 'PAID', paid_amount = amount, amount = amount - 100, payment_id = 'PAY-' || arrears_id,
                        payment_item_id = 'ITEM-' || arrears_id, paid_at = :now
                    WHERE arrears_id = :id
                    """).param("id", arrearsId).param("now", START).update();
            jdbc.sql("""
                    UPDATE member SET unpaid_count = unpaid_count - 1
                    WHERE user_id = (SELECT user_id FROM arrears WHERE arrears_id = ?)
                    """).param(arrearsId).update();
            jdbc.sql("""
                    INSERT INTO charge_revision
                        (rental_id, revision, tenant_id, amount, end_reason, result, received_at, processed_at)
                    SELECT rental_id, 2, tenant_id, amount, 'RETURNED', 'APPLIED', :now, :now
                    FROM arrears WHERE arrears_id = :id
                    """).param("id", arrearsId).param("now", START).update();
            jdbc.sql("""
                    INSERT INTO charge_correction
                        (rental_id, revision, arrears_id, user_id, tenant_id, before_amount, after_amount, refund_amount,
                         status, attempt_seq, completed_at)
                    SELECT rental_id, 2, arrears_id, user_id, tenant_id, amount + 100, amount,
                           CASE WHEN :status = 'FIXED' THEN 0 ELSE 100 END, :status,
                           CASE WHEN :status = 'FIXED' THEN 0 ELSE 1 END, CASE WHEN :status = 'REFUNDED' THEN :now END
                    FROM arrears WHERE arrears_id = :id
                    """)
                    .param("id", arrearsId)
                    .param("status", status)
                    .param("now", START)
                    .update();
        }

        /** 등록해 둔 미납을 납부한 뒤 100원 감액한 정정과 그 환불 시도. 환불 사유 번호는 {@code 미납 번호:2:1}이다. */
        public void addDiffRefund(
                String arrearsId, String status, int checkCount, @Nullable OffsetDateTime nextCheckAt) {
            addCorrection(arrearsId, status.equals("FAILED") ? "MANUAL" : "REFUND_WAIT");
            jdbc.sql("UPDATE arrears SET refund_requested_total = 100 WHERE arrears_id = ?")
                    .param(arrearsId)
                    .update();
            jdbc.sql("""
                    INSERT INTO diff_refund
                        (refund_reason_id, rental_id, revision, attempt_seq, tenant_id, payment_id, payment_item_id,
                         amount, status, check_count, next_check_at)
                    SELECT rental_id || ':2:1', rental_id, 2, 1, tenant_id, payment_id, payment_item_id, 100, :status,
                           :checkCount, :nextCheckAt
                    FROM arrears WHERE arrears_id = :id
                    """)
                    .param("id", arrearsId)
                    .param("status", status)
                    .param("checkCount", checkCount)
                    .param("nextCheckAt", nextCheckAt)
                    .update();
        }

        /** 청구 담당 계정의 사본 */
        public void addOperator(String accountId, String status, long stateVersion) {
            jdbc.sql("INSERT INTO billing_operator (account_id, status, state_version, synced_at) VALUES (?, ?, ?, ?)")
                    .param(accountId)
                    .param(status)
                    .param(stateVersion)
                    .param(START)
                    .update();
        }

        /** 지자체 001의 회원 U1에게 {@code START}에 생긴, 담당자를 기다리는 확인 건 */
        public void addCase(String caseId, String caseType, String targetType, String targetId) {
            jdbc.sql("""
                    INSERT INTO ops_case
                        (case_id, case_type, handling, target_type, target_id, tenant_id, user_id, opened_at)
                    VALUES (:caseId, :caseType, 'ASSIGN', :targetType, :targetId, '001', 'U1', :now)
                    """)
                    .param("caseId", caseId)
                    .param("caseType", caseType)
                    .param("targetType", targetType)
                    .param("targetId", targetId)
                    .param("now", START)
                    .update();
        }

        /** 중앙 MASTER M1이 {@code START}에 배정한 것으로 바꾼다. 배정 변경 순서도 하나 오른다. */
        public void assignCase(String caseId, String accountId, long stateVersion) {
            jdbc.sql("""
                    UPDATE ops_case
                    SET assignee_id = :accountId, assignee_version = :stateVersion, assigned_by = 'M1',
                        assigned_at = :now, assign_seq = assign_seq + 1
                    WHERE case_id = :caseId
                    """)
                    .param("caseId", caseId)
                    .param("accountId", accountId)
                    .param("stateVersion", stateVersion)
                    .param("now", START)
                    .update();
        }

        /** 확인 건마다 대상, 상태, 이력을 차례로 적는다. 닫힌 건은 닫은 한국 시각을 붙인다. */
        public List<String> cases() {
            return texts("""
                    SELECT concat(target_id, '=', status, to_char(closed_at AT TIME ZONE 'Asia/Seoul', '/HH24:MI'), ' ',
                                  (SELECT string_agg(action || ':' || actor_type, ',' ORDER BY history_id)
                                   FROM ops_case_history h WHERE h.case_id = c.case_id))
                    FROM ops_case c ORDER BY target_id
                    """);
        }

        public Map<String, Object> row(String sql) {
            return jdbc.sql(sql).query().singleRow();
        }

        public List<String> texts(String sql) {
            return jdbc.sql(sql).query(String.class).list();
        }

        public int count(String table) {
            return jdbc.sql("SELECT count(*) FROM " + table)
                    .query(Integer.class)
                    .single();
        }
    }
}
