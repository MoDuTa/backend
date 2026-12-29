package com.moduta.payment.application.reconciliation.mapper;

import com.moduta.payment.application.reconciliation.dto.DailyRefundResult;
import com.moduta.payment.application.reconciliation.dto.DailyRefundSummaryResult;
import com.moduta.payment.application.reconciliation.dto.MonthlyRecordResult;
import com.moduta.payment.application.reconciliation.dto.MonthlySummaryResult;
import com.moduta.payment.domain.payment.PaymentReadRepository.ItemTotals;
import com.moduta.payment.domain.payment.PaymentReadRepository.SucceededItem;
import com.moduta.payment.domain.refund.RefundReadRepository.CompletedRefund;
import com.moduta.payment.domain.refund.RefundReadRepository.RefundTotals;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** 대조 자료를 기능의 결과로 바꾼다. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface ReconciliationResultMapper {

    @Mapping(target = "paymentItemCount", source = "items.itemCount")
    @Mapping(target = "itemAmountTotal", source = "items.amount")
    @Mapping(target = "cardAmountTotal", source = "items.cardAmount")
    @Mapping(target = "mileageAmountTotal", source = "items.mileageAmount")
    @Mapping(target = "refundCount", source = "refunds.refundCount")
    @Mapping(target = "refundAmountTotal", source = "refunds.amount")
    @Mapping(target = "cardCancelAmountTotal", source = "refunds.cardCancelAmount")
    @Mapping(target = "mileageRestoreAmountTotal", source = "refunds.mileageRestoreAmount")
    MonthlySummaryResult toMonthlySummary(String tenantId, String month, ItemTotals items, RefundTotals refunds);

    @Mapping(target = "refundId", ignore = true)
    @Mapping(target = "refundReasonId", ignore = true)
    @Mapping(target = "cardCancelAmount", ignore = true)
    @Mapping(target = "mileageRestoreAmount", ignore = true)
    @Mapping(target = "completedAt", ignore = true)
    MonthlyRecordResult toMonthlyRecord(SucceededItem item);

    @Mapping(target = "sourceType", ignore = true)
    @Mapping(target = "sourceId", ignore = true)
    @Mapping(target = "sourceItemId", ignore = true)
    @Mapping(target = "cardAmount", ignore = true)
    @Mapping(target = "mileageAmount", ignore = true)
    @Mapping(target = "closedAt", ignore = true)
    MonthlyRecordResult toMonthlyRecord(CompletedRefund refund);

    @Mapping(target = "mileageRestoreAmountTotal", source = "refunds.mileageRestoreAmount")
    DailyRefundSummaryResult toDailySummary(String tenantId, String date, RefundTotals refunds);

    DailyRefundResult toDailyRefund(CompletedRefund refund);
}
