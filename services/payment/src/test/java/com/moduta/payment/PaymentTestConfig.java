package com.moduta.payment;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.payment.application.payment.CreatePayment;
import com.moduta.payment.application.payment.dto.CreatePaymentCommand;
import com.moduta.payment.application.payment.dto.RequestPaymentApprovalCommand;
import com.moduta.payment.domain.payment.ItemType;
import com.moduta.payment.domain.payment.MockCard;
import com.moduta.payment.domain.payment.SourceType;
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

    public record PaymentFixture(CreatePayment createPayment, JdbcClient jdbc) {

        /** 회원 U1의 결제 대기를 만들고 결제 번호를 돌려준다. */
        public String addPending(int... amounts) {
            return createPayment.execute(arrears("S1", amounts)).getPayment().getPaymentId();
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
            return jdbc.sql("""
                            SELECT concat_ws(' ', coalesce(from_status, '') || '>' || to_status, actor_type, actor_id)
                            FROM status_history
                            WHERE target_type = 'PAYMENT' AND target_id = ? AND tenant_id = '001'
                            ORDER BY history_id
                            """).param(paymentId).query(String.class).list();
        }

        public List<OutboxEvents.Saved> closedEvents() {
            return OutboxEvents.ofType(jdbc, "EV-PAY-01");
        }

        public int count(String table) {
            return jdbc.sql("SELECT count(*) FROM " + table)
                    .query(Integer.class)
                    .single();
        }
    }
}
