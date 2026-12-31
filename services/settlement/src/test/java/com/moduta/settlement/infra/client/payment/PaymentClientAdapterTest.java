package com.moduta.settlement.infra.client.payment;

import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.jsonResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.moduta.settlement.SettlementTestConfig.DECEMBER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.settlement.application.collection.dto.ReflectCollectionCommand;
import com.moduta.settlement.application.port.PaymentPort;
import com.moduta.settlement.application.port.PaymentPort.CollectionRecord;
import com.moduta.settlement.application.port.PaymentPort.RecordPage;
import com.moduta.settlement.application.port.PaymentUnansweredException;
import com.moduta.settlement.application.refund.dto.ReflectRefundCommand;
import com.moduta.settlement.domain.ItemType;
import com.moduta.settlement.domain.RecordSource;
import com.moduta.settlement.domain.monthly.MonthlyTotals;
import java.time.Instant;
import java.time.OffsetDateTime;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** 응답은 Payment API 명세서의 예시를 옮긴 것이다. */
@IntegrationTest
@SpringBootTest
class PaymentClientAdapterTest {

    private static final String TENANTS = "/internal/payment/monthly-tenants";
    private static final String SUMMARIES = "/internal/payment/monthly-summaries";
    private static final String RECORDS = "/internal/payment/monthly-records";
    private static final String SUMMARY = """
            {"data":{"tenantId":"001","month":"2026-12","paymentItemCount":2,"itemAmountTotal":"3000000000",
                     "cardAmountTotal":"2100000000","mileageAmountTotal":"900000000","refundCount":1,
                     "refundAmountTotal":"1000","cardCancelAmountTotal":"700","mileageRestoreAmountTotal":"300"}}""";
    private static final String ITEM = """
            {"recordType":"PAYMENT_ITEM","paymentId":"PAY-1","paymentItemId":"ITEM-1","userId":"USER-1",
             "tenantId":"001","itemType":"PASS","sourceType":"PURCHASE","sourceId":"PUR-1","sourceItemId":"PI-1",
             "amount":3000,"cardAmount":2100,"mileageAmount":900,"closedAt":"2026-12-01T10:01:12+09:00"}""";
    private static final String REFUND = """
            {"recordType":"REFUND","refundId":"REF-1","paymentItemId":"ITEM-1","paymentId":"PAY-1","userId":"USER-1",
             "tenantId":"001","itemType":"ARREARS","amount":1000,"cardCancelAmount":700,"mileageRestoreAmount":300,
             "completedAt":"2026-12-05T09:00:03+09:00"}""";

    @RegisterExtension
    static final WireMockExtension SOURCE = WireMockExtension.newInstance().build();

    @Autowired
    PaymentPort payment;

    @DynamicPropertySource
    static void ports(DynamicPropertyRegistry registry) {
        registry.add("moduta.local.ports.payment.central", SOURCE::getPort);
    }

    @Test
    @DisplayName("API-PAY-10 거래가 있는 지자체 목록을 받는다")
    void listsTenants() {
        stub(TENANTS, """
                {"data":{"month":"2026-12","tenantIds":["001","015"]}}""");

        assertThat(payment.listTenants(DECEMBER)).containsExactly("001", "015");
        SOURCE.verify(getRequestedFor(urlPathEqualTo(TENANTS))
                .withQueryParam("month", equalTo("2026-12"))
                .withHeader("X-Internal-Service", equalTo("settlement")));
    }

    @Test
    @DisplayName("API-PAY-11 문자열로 온 합계를 정수 범위를 넘어도 그대로 읽는다")
    void readsTotals() {
        stub(SUMMARIES, SUMMARY);

        assertThat(payment.getTotals("001", DECEMBER))
                .isEqualTo(new MonthlyTotals(2, 3_000_000_000L, 2_100_000_000L, 900_000_000L, 1, 1_000, 700, 300));
        SOURCE.verify(getRequestedFor(urlPathEqualTo(SUMMARIES))
                .withQueryParam("tenantId", equalTo("001"))
                .withQueryParam("month", equalTo("2026-12")));
    }

    @Test
    @DisplayName("API-PAY-12 수납 항목을 1,000건씩 받고 다음 자리로 이어서 부른다")
    void listsCollections() {
        stub(RECORDS, page(ITEM, "\"NEXT\""));

        RecordPage<CollectionRecord> page = payment.listCollections("001", DECEMBER, null);

        assertThat(page.nextCursor()).isEqualTo("NEXT");
        assertThat(page.records()).singleElement().satisfies(record -> {
            assertThat(record.paymentId()).isEqualTo("PAY-1");
            assertThat(record.closedAt().toInstant()).isEqualTo(Instant.parse("2026-12-01T01:01:12Z"));
            assertThat(record.item())
                    .isEqualTo(new ReflectCollectionCommand.Item("ITEM-1", ItemType.PASS, 3_000, 2_100, 900));
        });
        SOURCE.verify(getRequestedFor(urlPathEqualTo(RECORDS))
                .withQueryParam("recordType", equalTo("PAYMENT_ITEM"))
                .withQueryParam("size", equalTo("1000"))
                .withQueryParam("cursor", absent()));

        stub(RECORDS, page("", "null"));
        assertThat(payment.listCollections("001", DECEMBER, "NEXT").nextCursor())
                .isNull();
        SOURCE.verify(getRequestedFor(urlPathEqualTo(RECORDS)).withQueryParam("cursor", equalTo("NEXT")));
    }

    @Test
    @DisplayName("API-PAY-12 환불을 대조로 찾은 환불로 읽는다")
    void listsRefunds() {
        stub(RECORDS, page(REFUND, "null"));

        assertThat(payment.listRefunds("001", DECEMBER, null).records())
                .singleElement()
                .usingRecursiveComparison()
                .withEqualsForType((one, other) -> one.toInstant().equals(other.toInstant()), OffsetDateTime.class)
                .isEqualTo(ReflectRefundCommand.builder()
                        .refundId("REF-1")
                        .paymentId("PAY-1")
                        .paymentItemId("ITEM-1")
                        .tenantId("001")
                        .itemType(ItemType.ARREARS)
                        .amount(1_000)
                        .cardCancelAmount(700)
                        .mileageRestoreAmount(300)
                        .completedAt(OffsetDateTime.parse("2026-12-05T09:00:03+09:00"))
                        .source(RecordSource.RECON)
                        .build());
        SOURCE.verify(getRequestedFor(urlPathEqualTo(RECORDS)).withQueryParam("recordType", equalTo("REFUND")));
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 403, 500, 503})
    @DisplayName("F-SET-03 E1 어떤 오류로 답해도 답을 받지 못한 것으로 본다")
    void treatsErrorAsUnanswered(int status) {
        for (String path : new String[] {TENANTS, SUMMARIES, RECORDS}) {
            SOURCE.stubFor(get(urlPathEqualTo(path)).willReturn(jsonResponse("""
                    {"code":"PAY_ERROR","message":"오류"}""", status)));
        }

        assertUnanswered(() -> payment.listTenants(DECEMBER));
        assertUnanswered(() -> payment.getTotals("001", DECEMBER));
        assertUnanswered(() -> payment.listCollections("001", DECEMBER, null));
        assertUnanswered(() -> payment.listRefunds("001", DECEMBER, null));
    }

    @Test
    @DisplayName("F-SET-03 E1 다른 지자체나 달의 답, 빠진 값, 나아가지 않는 자리는 답을 받지 못한 것으로 본다")
    void treatsBrokenAsUnanswered() {
        stub(TENANTS, """
                {"data":{"month":"2026-11","tenantIds":["001"]}}""");
        assertUnanswered(() -> payment.listTenants(DECEMBER));
        stub(TENANTS, """
                {"data":{"month":"2026-12","tenantIds":["1"]}}""");
        assertUnanswered(() -> payment.listTenants(DECEMBER));

        stub(SUMMARIES, SUMMARY);
        assertUnanswered(() -> payment.getTotals("002", DECEMBER));
        stub(SUMMARIES, SUMMARY.replace("\"refundCount\":1,", ""));
        assertUnanswered(() -> payment.getTotals("001", DECEMBER));
        stub(SUMMARIES, "not json");
        assertUnanswered(() -> payment.getTotals("001", DECEMBER));

        stub(RECORDS, page(ITEM, "\"SAME\""));
        assertUnanswered(() -> payment.listCollections("001", DECEMBER, "SAME"));
        assertUnanswered(() -> payment.listCollections("002", DECEMBER, null));
        stub(RECORDS, page(REFUND, "null").replace("ARREARS", "UNKNOWN"));
        assertUnanswered(() -> payment.listRefunds("001", DECEMBER, null));
    }

    @Test
    @DisplayName("API-PAY-12 결제 종료와 환불 완료 시각의 한국 시간 달이 물은 달이 아니면 답을 받지 못한 것으로 본다")
    void treatsOtherMonthAsUnanswered() {
        stub(RECORDS, page(ITEM.replace("2026-12-01T10:01:12+09:00", "2026-11-30T14:59:59Z"), "null"));
        assertUnanswered(() -> payment.listCollections("001", DECEMBER, null));
        stub(RECORDS, page(REFUND.replace("2026-12-05T09:00:03+09:00", "2026-12-31T15:00:00Z"), "null"));
        assertUnanswered(() -> payment.listRefunds("001", DECEMBER, null));

        stub(RECORDS, page(ITEM.replace("2026-12-01T10:01:12+09:00", "2026-11-30T15:00:00Z"), "null"));
        assertThat(payment.listCollections("001", DECEMBER, null).records()).hasSize(1);
        stub(RECORDS, page(REFUND.replace("2026-12-05T09:00:03+09:00", "2026-12-31T14:59:59Z"), "null"));
        assertThat(payment.listRefunds("001", DECEMBER, null).records()).hasSize(1);
    }

    private static void assertUnanswered(ThrowingCallable call) {
        assertThatExceptionOfType(PaymentUnansweredException.class).isThrownBy(call);
    }

    private static void stub(String path, String body) {
        SOURCE.stubFor(get(urlPathEqualTo(path)).willReturn(okJson(body)));
    }

    private static String page(String rows, String nextCursor) {
        return """
                {"data":[%s],"page":{"size":1000,"nextCursor":%s}}""".formatted(rows, nextCursor);
    }
}
