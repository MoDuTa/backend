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
