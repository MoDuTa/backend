package com.moduta.settlement.domain.reconciliation;

import com.moduta.settlement.domain.monthly.HoldReason;
import com.moduta.settlement.domain.monthly.MonthlyTotals;
import java.time.LocalDate;
import java.util.function.ToLongFunction;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 지자체·정산월을 payment와 비교한 날마다의 결과(ERD 3.7) */
@Repository
@RequiredArgsConstructor
public class ReconciliationResultRepository {

    private final JdbcClient jdbc;

    /** 그날의 결과를 남긴다. 같은 날 다시 비교했으면 횟수와 채운 건수를 더하고 결과를 바꾼다. 확정으로 남긴 결과는 바꾸지 않는다. */
    public void save(ReconciliationResult result) {
        MonthlyTotals payment = result.getPaymentTotals();
        HoldReason holdReason = result.getHoldReason();
        jdbc.sql("""
                INSERT INTO reconciliation_result AS r
                    (tenant_id, settlement_month, run_date, outcome, hold_reason, compare_count, pay_collect_count,
                     pay_collect_amount, pay_collect_card_amount, pay_collect_mileage_amount, pay_refund_count,
                     pay_refund_amount, pay_refund_card_amount, pay_refund_mileage_amount, filled_collect_count,
                     filled_refund_count, compared_at)
                VALUES (:tenantId, :month, :runDate, :outcome, :holdReason, :compareCount,
                        CAST(:collectCount AS integer), CAST(:collectAmount AS bigint), CAST(:collectCard AS bigint),
                        CAST(:collectMileage AS bigint), CAST(:refundCount AS integer), CAST(:refundAmount AS bigint),
                        CAST(:refundCard AS bigint), CAST(:refundMileage AS bigint), :filledCollect, :filledRefund,
                        :comparedAt)
                ON CONFLICT (tenant_id, settlement_month, run_date) DO UPDATE
                SET outcome = EXCLUDED.outcome, hold_reason = EXCLUDED.hold_reason,
                    compare_count = r.compare_count + EXCLUDED.compare_count,
                    pay_collect_count = EXCLUDED.pay_collect_count, pay_collect_amount = EXCLUDED.pay_collect_amount,
                    pay_collect_card_amount = EXCLUDED.pay_collect_card_amount,
                    pay_collect_mileage_amount = EXCLUDED.pay_collect_mileage_amount,
                    pay_refund_count = EXCLUDED.pay_refund_count, pay_refund_amount = EXCLUDED.pay_refund_amount,
                    pay_refund_card_amount = EXCLUDED.pay_refund_card_amount,
                    pay_refund_mileage_amount = EXCLUDED.pay_refund_mileage_amount,
                    filled_collect_count = r.filled_collect_count + EXCLUDED.filled_collect_count,
                    filled_refund_count = r.filled_refund_count + EXCLUDED.filled_refund_count,
                    compared_at = EXCLUDED.compared_at
                WHERE r.outcome <> 'CLOSED'
                """)
                .param("tenantId", result.getTenantId())
                .param("month", result.getSettlementMonth())
                .param("runDate", result.getRunDate())
                .param("outcome", result.getOutcome().name())
                .param("holdReason", holdReason == null ? null : holdReason.name())
                .param("compareCount", result.getCompareCount())
                .param("collectCount", value(payment, MonthlyTotals::collectCount))
                .param("collectAmount", value(payment, MonthlyTotals::collectAmount))
                .param("collectCard", value(payment, MonthlyTotals::collectCardAmount))
                .param("collectMileage", value(payment, MonthlyTotals::collectMileageAmount))
                .param("refundCount", value(payment, MonthlyTotals::refundCount))
                .param("refundAmount", value(payment, MonthlyTotals::refundAmount))
                .param("refundCard", value(payment, MonthlyTotals::refundCardAmount))
                .param("refundMileage", value(payment, MonthlyTotals::refundMileageAmount))
                .param("filledCollect", result.getFilledCollectCount())
                .param("filledRefund", result.getFilledRefundCount())
                .param("comparedAt", result.getComparedAt())
                .update();
    }

    /** 이미 남긴 그날의 결과에 채운 건수만 더한다. 확정으로 남긴 결과에도 더하고, 그날의 결과가 없으면 아무것도 하지 않는다. */
    public void addFilledCounts(
            String tenantId, LocalDate month, LocalDate runDate, int collectCount, int refundCount) {
        jdbc.sql("""
                UPDATE reconciliation_result
                SET filled_collect_count = filled_collect_count + :collectCount,
                    filled_refund_count = filled_refund_count + :refundCount
                WHERE tenant_id = :tenantId AND settlement_month = :month AND run_date = :runDate
                """)
                .param("tenantId", tenantId)
                .param("month", month)
                .param("runDate", runDate)
                .param("collectCount", collectCount)
                .param("refundCount", refundCount)
                .update();
    }

    private static @Nullable Long value(@Nullable MonthlyTotals totals, ToLongFunction<MonthlyTotals> field) {
        return totals == null ? null : field.applyAsLong(totals);
    }
}
