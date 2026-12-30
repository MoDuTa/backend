package com.moduta.billing.application.arrears;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.arrears.dto.ArrearsCursor;
import com.moduta.billing.application.arrears.dto.ArrearsResult;
import com.moduta.billing.application.arrears.dto.ArrearsScope;
import com.moduta.billing.application.arrears.dto.ListMyArrearsQuery;
import com.moduta.billing.application.arrears.dto.MyArrearsResult;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@BillingTest
class ListMyArrearsTest {

    @Autowired
    ListMyArrears listMyArrears;

    @Autowired
    BillingFixture fixture;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void addArrears() {
        fixture.addTenant("001", "ACTIVE");
        fixture.addArrears("A1", "U1", "002", 500);
        fixture.addArrears("A2", "U1", "001", 3_000);
        fixture.addArrears("A3", "U1", "001", 2_000);
        fixture.addArrears("A4", "U1", "001", 900);
        fixture.addArrears("B1", "U2", "001", 700);
        jdbc.sql("UPDATE arrears SET occurred_at = occurred_at - interval '1 hour' WHERE arrears_id = 'A3'")
                .update();
        jdbc.sql("""
                UPDATE arrears SET status = 'PAID', paid_amount = 900, amount = 400, payment_id = 'PAY-0',
                       payment_item_id = 'ITEM-0', paid_at = occurred_at, refund_requested_total = 500, refunded_total = 300
                WHERE arrears_id = 'A4'
                """).update();
        fixture.addArrearsPayment("Q1", "U1", "001", null, false, "A3");
    }

    @Test
    @DisplayName("F-BIL-05 1·3단계 본인의 미납을 지자체별로 오래된 것부터 주고, 결제를 확인 중인 요청을 함께 보여 준다")
    void listsUnpaid() {
        List<ArrearsResult> items =
                list(null, ArrearsScope.UNPAID, null, 20).getPage().items();

        assertThat(items).extracting(ArrearsResult::getArrearsId).containsExactly("A3", "A2", "A1");
        assertThat(items.getFirst().getActiveArrearsPaymentId()).isEqualTo("Q1");
        assertThat(items.getFirst().getPaidAmount()).isNull();
        assertThat(items.getLast().getActiveArrearsPaymentId()).isNull();
    }

    @Test
    @DisplayName("F-BIL-05 납부 뒤 줄어든 미납은 처음 낸 금액, 지금 확정액, 환불 예정액과 완료액을 나눠 준다")
    void listsPaid() {
        ArrearsResult paid =
                list("001", ArrearsScope.ALL, null, 20).getPage().items().getLast();

        assertThat(paid.getArrearsId()).isEqualTo("A4");
        assertThat(paid.getStatus()).isEqualTo("PAID");
        assertThat(paid.getPaidAmount()).isEqualTo(900);
        assertThat(paid.getAmount()).isEqualTo(400);
        assertThat(paid.getRefundRequestedTotal()).isEqualTo(500);
        assertThat(paid.getRefundedTotal()).isEqualTo(300);
    }

    @Test
    @DisplayName("F-BIL-05 2단계 합계는 목록의 조건과 관계없이 전국의 미납으로 내고, 이름을 모르는 지자체도 뺀 채 넘기지 않는다")
    void summarizesAll() {
        MyArrearsResult.Summary summary = list("002", ArrearsScope.ALL, null, 1).getSummary();

        assertThat(summary.getUnpaidTotal()).isEqualTo(5_500);
        assertThat(summary.getUnpaidCount()).isEqualTo(3);
        assertThat(summary.getIsRentalRestricted()).isTrue();
        assertThat(summary.getByTenant())
                .usingRecursiveFieldByFieldElementComparator()
                .containsExactly(tenant("001", "가람시", 5_000, 2), tenant("002", null, 500, 1));
    }

    @Test
    @DisplayName("F-BIL-05 미납이 없으면 합계는 0원이고 대여 제한이 아니다")
    void summarizesNothing() {
        MyArrearsResult result = listMyArrears.execute(ListMyArrearsQuery.builder()
                .userId("U9")
                .scope(ArrearsScope.UNPAID)
                .size(20)
                .build());

        assertThat(result.getPage().items()).isEmpty();
        assertThat(result.getSummary().getUnpaidTotal()).isZero();
        assertThat(result.getSummary().getIsRentalRestricted()).isFalse();
    }

    @Test
    @DisplayName("API-BIL-06 같은 시각에 생긴 미납이 있어도 한 건씩 넘겨 빠짐없이 한 번씩 받는다")
    void pages() {
        List<String> seen = new ArrayList<>();
        @Nullable ArrearsCursor after = null;
        do {
            MyArrearsResult page = list(null, ArrearsScope.ALL, after, 1);
            page.getPage().items().forEach(item -> seen.add(item.getArrearsId()));
            after = page.getPage().nextKey();
        } while (after != null);

        assertThat(seen).containsExactly("A3", "A2", "A4", "A1");
    }

    private MyArrearsResult list(
            @Nullable String tenantId, ArrearsScope scope, @Nullable ArrearsCursor after, int size) {
        return listMyArrears.execute(ListMyArrearsQuery.builder()
                .userId("U1")
                .tenantId(tenantId)
                .scope(scope)
                .after(after)
                .size(size)
                .build());
    }

    private static MyArrearsResult.TenantSummary tenant(
            String tenantId, @Nullable String tenantName, long total, long count) {
        return MyArrearsResult.TenantSummary.builder()
                .tenantId(tenantId)
                .tenantName(tenantName)
                .unpaidTotal(total)
                .unpaidCount(count)
                .build();
    }
}
