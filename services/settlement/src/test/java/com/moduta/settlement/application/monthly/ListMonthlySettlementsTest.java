package com.moduta.settlement.application.monthly;

import static com.moduta.settlement.SettlementTestConfig.DECEMBER;
import static com.moduta.settlement.SettlementTestConfig.item;
import static com.moduta.settlement.SettlementTestConfig.payment;
import static com.moduta.settlement.SettlementTestConfig.refund;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.settlement.SettlementTest;
import com.moduta.settlement.SettlementTestConfig.SettlementFixture;
import com.moduta.settlement.application.collection.ReflectCollection;
import com.moduta.settlement.application.monthly.dto.GetMonthlySettlementSummaryCommand;
import com.moduta.settlement.application.monthly.dto.ListMonthlySettlementsCommand;
import com.moduta.settlement.application.monthly.dto.MonthlySettlementResult;
import com.moduta.settlement.application.monthly.dto.MonthlySettlementSummaryResult;
import com.moduta.settlement.application.monthly.dto.MonthlySettlementSummaryResult.ByStatus;
import com.moduta.settlement.application.refund.ReflectRefund;
import com.moduta.settlement.domain.SettlementErrorCode;
import com.moduta.settlement.domain.monthly.HoldReason;
import com.moduta.settlement.domain.monthly.SettlementStatus;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 목록과 합계는 같은 조건을 쓰므로 같은 자료로 함께 본다. */
@SettlementTest
class ListMonthlySettlementsTest {

    private static final LocalDate NOVEMBER = LocalDate.of(2026, 11, 1);

    @Autowired
    ListMonthlySettlements listMonthlySettlements;

    @Autowired
    GetMonthlySettlementSummary getMonthlySettlementSummary;

    @Autowired
    ReflectCollection reflectCollection;

    @Autowired
    ReflectRefund reflectRefund;

    @Autowired
    SettlementFixture fixture;

    /** 11월은 001 확정(1,000원), 002 보류(2,000원). 12월은 001 집계 중(-1,000원). 10월은 범위 밖이다. */
    @BeforeEach
    void prepare() {
        collect("002", "2026-11-05T10:00:00+09:00", 2_000);
        fixture.holdMonth("002", NOVEMBER);
        collect("001", "2026-11-05T10:00:00+09:00", 1_000);
        reflectRefund.execute(refund("REF-1", "PAY-001-1000", "ITEM-001-1000")
                .cardCancelAmount(1_000)
                .mileageRestoreAmount(0)
                .build());
        fixture.closeMonth("001", NOVEMBER);
        collect("001", "2026-10-05T10:00:00+09:00", 7_000);
    }

    @Test
    @DisplayName("F-SET-02 3단계 월 정산이 있는 지자체와 달만 정산월, 지자체 번호 순서로 준다")
    void listsInOrder() {
        List<MonthlySettlementResult> months = list(command()).items();

        assertThat(months)
                .extracting(
                        MonthlySettlementResult::getSettlementMonth,
                        MonthlySettlementResult::getTenantId,
                        MonthlySettlementResult::getStatus,
                        MonthlySettlementResult::getHoldReason,
                        MonthlySettlementResult::getSettlementAmount)
                .containsExactly(
                        tuple(NOVEMBER, "001", SettlementStatus.CLOSED, null, 1_000L),
                        tuple(NOVEMBER, "002", SettlementStatus.HOLD, HoldReason.MISMATCH, 2_000L),
                        tuple(DECEMBER, "001", SettlementStatus.OPEN, null, -1_000L));
    }

    @Test
    @DisplayName("F-SET-02 3단계 한 건씩 나눠 받아도 빠지거나 겹치지 않는다")
    void pages() {
        List<String> read = new ArrayList<>();
        String cursor = null;
        do {
            PageSlice<MonthlySettlementResult, String> page =
                    list(command().size(1).cursor(cursor));
            page.items().forEach(month -> read.add(month.getSettlementMonth() + " " + month.getTenantId()));
            cursor = page.nextKey();
        } while (cursor != null);

        assertThat(read).containsExactly("2026-11-01 001", "2026-11-01 002", "2026-12-01 001");
    }

    @Test
    @DisplayName("F-SET-02 2단계 지자체와 상태로 좁히고, 맞는 것이 없으면 빈 목록과 0원을 준다")
    void filters() {
        assertThat(list(command().tenantId("001")).items()).hasSize(2);
        assertThat(list(command().status(SettlementStatus.HOLD)).items())
                .extracting(MonthlySettlementResult::getTenantId)
                .containsExactly("002");
        assertThat(list(command().tenantId("003")).items()).isEmpty();
        assertThat(summary("003", null).getTotal().getCount()).isZero();
        assertThat(summary("003", null).getByStatus()).hasSize(3);
    }

    @Test
    @DisplayName("F-SET-02 3단계 세 상태의 건수와 합계를 늘 주고 총합은 그 합이다")
    void sumsByStatus() {
        MonthlySettlementSummaryResult all = summary(null, null);

        assertThat(all.getByStatus())
                .extracting(ByStatus::getStatus, ByStatus::getCount, ByStatus::getSettlementAmount)
                .containsExactly(
                        tuple(SettlementStatus.OPEN, 1L, -1_000L),
                        tuple(SettlementStatus.HOLD, 1L, 2_000L),
                        tuple(SettlementStatus.CLOSED, 1L, 1_000L));
        assertThat(all.getTotal().getCount()).isEqualTo(3);
        assertThat(all.getTotal().getNetCardAmount()).isEqualTo(2_000);
        assertThat(all.getTotal().getSettlementAmount()).isEqualTo(2_000);

        assertThat(summary(null, SettlementStatus.CLOSED).getByStatus())
                .extracting(ByStatus::getCount)
                .containsExactly(0L, 0L, 1L);
    }

    @Test
    @DisplayName("F-SET-02 E1 다른 조건이나 크기에서 받은 커서와 읽을 수 없는 커서를 거절한다")
    void rejectsForeignCursor() {
        String cursor = list(command().size(1)).nextKey();

        for (ListMonthlySettlementsCommand.ListMonthlySettlementsCommandBuilder changed : List.of(
                command().size(2).cursor(cursor),
                command().size(1).tenantId("001").cursor(cursor),
                command().size(1).cursor("읽을 수 없음"))) {
            assertThatThrownBy(() -> list(changed))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            rejection -> assertThat(rejection.getErrorCode())
                                    .isEqualTo(SettlementErrorCode.SET_INVALID_CURSOR));
        }
    }

    private void collect(String tenantId, String paidAt, int amount) {
        String key = tenantId + "-" + amount;
        reflectCollection.execute(payment("PAY-" + key, item("ITEM-" + key, amount, amount, 0))
                .tenantId(tenantId)
                .closedAt(OffsetDateTime.parse(paidAt))
                .build());
    }

    private static ListMonthlySettlementsCommand.ListMonthlySettlementsCommandBuilder command() {
        return ListMonthlySettlementsCommand.builder()
                .fromMonth("2026-11")
                .toMonth("2026-12")
                .size(50);
    }

    private PageSlice<MonthlySettlementResult, String> list(
            ListMonthlySettlementsCommand.ListMonthlySettlementsCommandBuilder command) {
        return listMonthlySettlements.execute(command.build());
    }

    private MonthlySettlementSummaryResult summary(String tenantId, SettlementStatus status) {
        return getMonthlySettlementSummary.execute(GetMonthlySettlementSummaryCommand.builder()
                .fromMonth("2026-11")
                .toMonth("2026-12")
                .tenantId(tenantId)
                .status(status)
                .build());
    }
}
