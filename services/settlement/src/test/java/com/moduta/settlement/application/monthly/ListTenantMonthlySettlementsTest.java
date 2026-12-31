package com.moduta.settlement.application.monthly;

import static com.moduta.settlement.SettlementTestConfig.DECEMBER;
import static com.moduta.settlement.SettlementTestConfig.item;
import static com.moduta.settlement.SettlementTestConfig.payment;
import static com.moduta.settlement.SettlementTestConfig.refund;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.moduta.settlement.SettlementTest;
import com.moduta.settlement.SettlementTestConfig.SettlementFixture;
import com.moduta.settlement.application.collection.ReflectCollection;
import com.moduta.settlement.application.monthly.dto.ItemTotalResult;
import com.moduta.settlement.application.monthly.dto.ListTenantMonthlySettlementsCommand;
import com.moduta.settlement.application.monthly.dto.TenantMonthlySettlementResult;
import com.moduta.settlement.application.refund.ReflectRefund;
import com.moduta.settlement.domain.ItemType;
import com.moduta.settlement.domain.monthly.SettlementStatus;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@SettlementTest
class ListTenantMonthlySettlementsTest {

    @Autowired
    ListTenantMonthlySettlements listTenantMonthlySettlements;

    @Autowired
    ReflectCollection reflectCollection;

    @Autowired
    ReflectRefund reflectRefund;

    @Autowired
    SettlementFixture fixture;

    @Test
    @DisplayName("F-SET-01 3단계 지금까지 반영한 합계로 순금액을 계산하고 없는 항목 종류는 0으로 준다")
    void calculatesOpenMonth() {
        reflectCollection.execute(payment("PAY-1", "ITEM-1"));
        reflectRefund.execute(refund("REF-1", "PAY-1", "ITEM-1").build());
        reflectCollection.execute(payment("PAY-2", item("ITEM-2", 9_000, 9_000, 0))
                .tenantId("002")
                .build());

        TenantMonthlySettlementResult december = execute("2026-12", "2026-12").getFirst();

        assertThat(december.getSettlementMonth()).isEqualTo(DECEMBER);
        assertThat(december.isHasTransactions()).isTrue();
        assertThat(december.getStatus()).isEqualTo(SettlementStatus.OPEN);
        assertThat(december.getCollectAmount()).isEqualTo(3_000);
        assertThat(december.getNetCardAmount()).isEqualTo(1_400);
        assertThat(december.getNetMileageAmount()).isEqualTo(600);
        assertThat(december.getSettlementAmount()).isEqualTo(2_000);
        assertThat(december.getClosedAt()).isNull();
        assertThat(december.getItemTotals())
                .extracting(
                        ItemTotalResult::getItemType,
                        ItemTotalResult::getCollectCount,
                        ItemTotalResult::getCollectMileageAmount,
                        ItemTotalResult::getRefundCardAmount)
                .containsExactly(tuple(ItemType.PASS, 1L, 900L, 700L), tuple(ItemType.ARREARS, 0L, 0L, 0L));
    }

    @Test
    @DisplayName("F-SET-01 A1 월 정산이 없는 달도 0원으로 채워 범위의 모든 달을 이른 달부터 준다")
    void fillsEmptyMonths() {
        reflectCollection.execute(payment("PAY-1", "ITEM-1"));
        fixture.closeMonth("001", DECEMBER);

        List<TenantMonthlySettlementResult> months = execute("2026-10", "2027-01");

        assertThat(months)
                .extracting(
                        TenantMonthlySettlementResult::getSettlementMonth,
                        TenantMonthlySettlementResult::isHasTransactions,
                        TenantMonthlySettlementResult::getStatus,
                        TenantMonthlySettlementResult::getSettlementAmount,
                        month -> month.getItemTotals().size())
                .containsExactly(
                        tuple(LocalDate.of(2026, 10, 1), false, null, 0L, 0),
                        tuple(LocalDate.of(2026, 11, 1), false, null, 0L, 0),
                        tuple(DECEMBER, true, SettlementStatus.CLOSED, 3_000L, 2),
                        tuple(LocalDate.of(2027, 1, 1), false, null, 0L, 0));
        assertThat(months.get(2).getClosedAt()).isNotNull();
    }

    private List<TenantMonthlySettlementResult> execute(String from, String to) {
        return listTenantMonthlySettlements.execute(ListTenantMonthlySettlementsCommand.builder()
                .tenantId("001")
                .fromMonth(from)
                .toMonth(to)
                .build());
    }
}
