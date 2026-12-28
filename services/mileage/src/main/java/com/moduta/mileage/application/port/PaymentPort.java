package com.moduta.mileage.application.port;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** F-MIL-08·11 payment 내부 조회 API(API-PAY-09·13·14) 호출 포트. */
public interface PaymentPort {

    /** API-PAY-09 결제 상태 여러 건 조회(최대 100건). 무응답·503·오류 시 empty. */
    Optional<List<PaymentStatusItem>> queryPaymentStatuses(List<String> paymentIds);

    /** API-PAY-13 하루 환불 합계 조회. 무응답·503·오류 시 empty. */
    Optional<DailyRefundSummary> fetchDailyRefundSummary(String tenantId, LocalDate date);

    /** API-PAY-14 하루 환불 목록 조회(커서 페이지네이션). 무응답·503·오류 시 empty. */
    Optional<DailyRefundPage> fetchDailyRefunds(String tenantId, LocalDate date, @Nullable String cursor, int size);

    record PaymentStatusItem(
            String paymentId,
            boolean found,
            @Nullable String status,
            @Nullable Instant closedAt,
            @Nullable Integer mileageLastSeq) {}

    record DailyRefundSummary(String tenantId, LocalDate date, int refundCount, long mileageRestoreAmountTotal) {}

    record DailyRefundItem(
            String refundReasonId,
            String paymentId,
            String userId,
            String tenantId,
            int mileageRestoreAmount,
            Instant completedAt) {}

    record DailyRefundPage(
            List<DailyRefundItem> items, @Nullable String nextCursor, int size) {}
}
