package com.moduta.payment;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.payment.application.payment.CreatePayment;
import com.moduta.payment.application.payment.dto.CreatePaymentCommand;
import com.moduta.payment.application.payment.dto.RequestPaymentApprovalCommand;
import com.moduta.payment.domain.payment.ItemType;
import com.moduta.payment.domain.payment.MockCard;
import com.moduta.payment.domain.payment.SourceType;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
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

/** 결제 시험이 함께 쓰는 시계와 자료 */
@TestConfiguration(proxyBeanMethods = false)
public class PaymentTestConfig {

    public static final OffsetDateTime START = OffsetDateTime.parse("2026-12-19T10:00:00+09:00");

    @Bean
    @Primary
    MovableClock movableClock() {
        return MovableClock.at("2026-12-19T10:00:00");
    }

    @Bean
    PaymentFixture paymentFixture(CreatePayment createPayment, JdbcClient jdbc) {
        return new PaymentFixture(createPayment, jdbc);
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

    /** 미납 {@code A1}, {@code A2}…를 이 금액으로 담은 미납 결제 요청 */
    public static CreatePaymentCommand arrears(String sourceId, int... amounts) {
        List<CreatePaymentCommand.Item> items = new ArrayList<>();
        for (int amount : amounts) {
            items.add(item(ItemType.ARREARS, "A" + (items.size() + 1), amount));
        }
        return command(SourceType.ARREARS_PAYMENT, sourceId, "U1", "001", items);
    }

    public static CreatePaymentCommand command(
            SourceType sourceType,
            String sourceId,
            String userId,
            String tenantId,
            List<CreatePaymentCommand.Item> items) {
        return CreatePaymentCommand.builder()
                .sourceType(sourceType)
                .sourceId(sourceId)
                .userId(userId)
                .tenantId(tenantId)
                .items(items)
                .build();
    }

    public static CreatePaymentCommand.Item item(ItemType itemType, String sourceItemId, int amount) {
        return CreatePaymentCommand.Item.builder()
                .itemType(itemType)
                .sourceItemId(sourceItemId)
                .amount(amount)
                .build();
    }

    public static RequestPaymentApprovalCommand approval(
            String paymentId, int mileageAmount, @Nullable MockCard mockCard) {
        return RequestPaymentApprovalCommand.builder()
                .paymentId(paymentId)
                .userId("U1")
                .mileageAmount(mileageAmount)
                .mockCard(mockCard)
                .build();
    }

    /** 저장한 시각이 시작 시각에서 얼마나 지났는지. 비어 있으면 null */
    public static @Nullable Duration sinceStart(Map<String, Object> row, String column) {
        Timestamp value = (Timestamp) row.get(column);
        return value == null ? null : Duration.between(START.toInstant(), value.toInstant());
    }

    public record PaymentFixture(CreatePayment createPayment, JdbcClient jdbc) {

        /** 회원 U1의 결제 대기를 만들고 결제 번호를 돌려준다. */
        public String addPending(int... amounts) {
            return createPayment.execute(arrears("S1", amounts)).getPayment().getPaymentId();
        }

        /** 이 지자체에 미납 하나를 담은 결제 대기 */
        public String addPending(String sourceId, String tenantId, int amount) {
            return createPayment
                    .execute(command(
                            SourceType.ARREARS_PAYMENT,
                            sourceId,
                            "U1",
                            tenantId,
                            List.of(item(ItemType.ARREARS, "A1", amount))))
                    .getPayment()
                    .getPaymentId();
        }

        /** 지금 성공한 지자체 001의 결제. 항목 하나를 이 마일리지와 카드로 나눠 냈다. */
        public String addSucceeded(String sourceId, int mileageAmount, int cardAmount) {
            return addSucceeded(sourceId, "001", mileageAmount, cardAmount);
        }

        public String addSucceeded(String sourceId, String tenantId, int mileageAmount, int cardAmount) {
            String paymentId = addPending(sourceId, tenantId, mileageAmount + cardAmount);
            jdbc.sql("UPDATE payment_item SET mileage_amount = ?, card_amount = ? WHERE payment_id = ?")
                    .params(mileageAmount, cardAmount, paymentId)
                    .update();
            jdbc.sql("""
                            UPDATE payment
                            SET status = 'SUCCEEDED', request_seq = 1, mileage_amount = :mileage, card_amount = :card,
                                last_hold_seq = CASE WHEN :mileage > 0 THEN 1 END,
                                mock_card = CASE WHEN :card > 0 THEN 'APPROVE' END,
                                approval_requested_at = CASE WHEN :card > 0 THEN expires_at - INTERVAL '3 minutes' END,
                                closed_at = expires_at - INTERVAL '3 minutes'
                            WHERE payment_id = :paymentId
                            """)
                    .param("mileage", mileageAmount)
                    .param("card", cardAmount)
                    .param("paymentId", paymentId)
                    .update();
            return paymentId;
        }

        /** 항목이 하나인 결제의 항목 번호 */
        public String itemId(String paymentId) {
            return jdbc.sql("SELECT payment_item_id FROM payment_item WHERE payment_id = ?")
                    .param(paymentId)
                    .query(String.class)
                    .single();
        }

        /** 항목이 하나인 결제의 환불 누계 {@code 마일리지/카드} */
        public String refunded(String paymentId) {
            return jdbc.sql("""
                            SELECT refunded_mileage_amount || '/' || refunded_card_amount
                            FROM payment_item WHERE payment_id = ?
                            """).param(paymentId).query(String.class).single();
        }

        public Map<String, Object> refund(String refundId) {
            return jdbc.sql("SELECT * FROM refund WHERE refund_id = ?")
                    .param(refundId)
                    .query()
                    .singleRow();
        }

        public Map<String, Object> abnormalCancel(String paymentId) {
            return jdbc.sql("SELECT * FROM abnormal_cancel WHERE payment_id = ?")
                    .param(paymentId)
                    .query()
                    .singleRow();
        }

        public Map<String, Object> payment(String paymentId) {
            return jdbc.sql("SELECT * FROM payment WHERE payment_id = ?")
                    .param(paymentId)
                    .query()
                    .singleRow();
        }

        /** 저장한 순서대로 항목마다 {@code 마일리지/카드} */
        public List<String> splits(String paymentId) {
            return jdbc.sql("""
                            SELECT coalesce(mileage_amount::text, '-') || '/' || coalesce(card_amount::text, '-')
                            FROM payment_item WHERE payment_id = ? ORDER BY item_seq
                            """).param(paymentId).query(String.class).list();
        }

        /** 남긴 순서대로 이력마다 {@code 이전>다음 주체 회원} */
        public List<String> histories(String paymentId) {
            return histories("PAYMENT", paymentId);
        }

        public List<String> histories(String targetType, String targetId) {
            return jdbc.sql("""
                            SELECT concat_ws(' ', coalesce(from_status, '') || '>' || to_status, actor_type, actor_id)
                            FROM status_history
                            WHERE target_type = ? AND target_id = ? AND tenant_id = '001'
                            ORDER BY history_id
                            """)
                    .params(targetType, targetId)
                    .query(String.class)
                    .list();
        }

        public List<OutboxEvents.Saved> closedEvents() {
            return OutboxEvents.ofType(jdbc, "EV-PAY-01");
        }

        public List<OutboxEvents.Saved> events(String eventType) {
            return OutboxEvents.ofType(jdbc, eventType);
        }

        public int count(String table) {
            return jdbc.sql("SELECT count(*) FROM " + table)
                    .query(Integer.class)
                    .single();
        }
    }
}
