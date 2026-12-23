package com.moduta.simulator.application.pg;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.simulator.domain.pg.MockCard;
import java.time.OffsetDateTime;
import java.util.Map;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 결제 시뮬레이터 시험이 함께 쓰는 시계와 자료 */
@TestConfiguration(proxyBeanMethods = false)
class PgTestConfig {

    static final OffsetDateTime START = OffsetDateTime.parse("2026-12-23T09:00:00+09:00");

    @Bean
    @Primary
    MovableClock movableClock() {
        return MovableClock.at("2026-12-23T09:00:00");
    }

    @Bean
    PgFixture pgFixture(JdbcClient jdbc, ApprovePayment approvePayment) {
        return new PgFixture(jdbc, approvePayment);
    }

    record PgFixture(JdbcClient jdbc, ApprovePayment approvePayment) {

        void approve(String paymentId, int amount) {
            pay(paymentId, amount, MockCard.APPROVE);
        }

        void pay(String paymentId, int amount, MockCard card) {
            approvePayment.execute(PgCommands.approve(paymentId, amount, card));
        }

        void turnOn(String anomalyType) {
            jdbc.sql("""
                            INSERT INTO anomaly_setting (target_type, target_id, anomaly_type, turned_on_by)
                            VALUES ('PG', 'PG', ?, 'root')
                            """).param(anomalyType).update();
        }

        void turnOffAll() {
            jdbc.sql("DELETE FROM anomaly_setting").update();
        }

        int canceledTotal(String paymentId) {
            return jdbc.sql("SELECT canceled_total FROM mock_payment WHERE payment_id = ?")
                    .param(paymentId)
                    .query(Integer.class)
                    .single();
        }

        int count(String table) {
            return jdbc.sql("SELECT count(*) FROM " + table)
                    .query(Integer.class)
                    .single();
        }

        Map<String, Object> cancel(String refundId) {
            return jdbc.sql("SELECT * FROM mock_cancel WHERE refund_id = ?")
                    .param(refundId)
                    .query()
                    .singleRow();
        }
    }
}
