package com.moduta.settlement.infra.client.payment;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.response.PageResponse;
import com.moduta.settlement.application.collection.dto.ReflectCollectionCommand;
import com.moduta.settlement.application.port.PaymentPort;
import com.moduta.settlement.application.port.PaymentUnansweredException;
import com.moduta.settlement.application.refund.dto.ReflectRefundCommand;
import com.moduta.settlement.domain.ItemType;
import com.moduta.settlement.domain.RecordSource;
import com.moduta.settlement.domain.monthly.MonthlyTotals;
import com.moduta.settlement.domain.monthly.SettlementMonth;
import com.moduta.settlement.infra.client.payment.dto.MonthlyRecordClientResponse;
import com.moduta.settlement.infra.client.payment.dto.MonthlySummaryClientResponse;
import com.moduta.settlement.infra.client.payment.dto.MonthlyTenantsClientResponse;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.converter.HttpMessageConversionException;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

/**
 * payment의 월 대사 자료(API-PAY-10~12).
 *
 * <p>무응답과 오류, 계약과 다른 답을 가리지 않고 답을 받지 못한 것으로 본다(API 명세서 3.1). 틀린 값으로 비교하거나 채우지 않게 하려는 것이다.
 */
@Component
@RequiredArgsConstructor
class PaymentClientAdapter implements PaymentPort {

    /** 한 번에 받는 항목 수(API 명세서 3.1의 안) */
    private static final int PAGE_SIZE = 1_000;

    private static final Pattern TENANT_ID = Pattern.compile("[0-9]{3}");

    private final PaymentClient client;

    @Override
    public List<String> listTenants(LocalDate month) {
        return call(() -> {
            String requested = toMonth(month);
            MonthlyTenantsClientResponse data = data(client.listMonthlyTenants(requested));
            requireSame("정산월", requested, data.getMonth());
            List<String> tenantIds = new ArrayList<>();
            for (String tenantId : require("tenantIds", data.getTenantIds())) {
                if (tenantId == null || !TENANT_ID.matcher(tenantId).matches()) {
                    throw new IllegalArgumentException("지자체 번호의 형식이 다릅니다: " + tenantId);
                }
                tenantIds.add(tenantId);
            }
            return tenantIds;
        });
    }

    @Override
    public MonthlyTotals getTotals(String tenantId, LocalDate month) {
        return call(() -> {
            String requested = toMonth(month);
            MonthlySummaryClientResponse data = data(client.getMonthlySummary(tenantId, requested));
            requireSame("지자체", tenantId, data.getTenantId());
            requireSame("정산월", requested, data.getMonth());
            return new MonthlyTotals(
                    require("paymentItemCount", data.getPaymentItemCount()),
                    toAmount("itemAmountTotal", data.getItemAmountTotal()),
                    toAmount("cardAmountTotal", data.getCardAmountTotal()),
                    toAmount("mileageAmountTotal", data.getMileageAmountTotal()),
                    require("refundCount", data.getRefundCount()),
                    toAmount("refundAmountTotal", data.getRefundAmountTotal()),
                    toAmount("cardCancelAmountTotal", data.getCardCancelAmountTotal()),
                    toAmount("mileageRestoreAmountTotal", data.getMileageRestoreAmountTotal()));
        });
    }

    @Override
    public RecordPage<CollectionRecord> listCollections(String tenantId, LocalDate month, @Nullable String cursor) {
        return listRecords(
                tenantId,
                month,
                "PAYMENT_ITEM",
                cursor,
                MonthlyRecordClientResponse::getClosedAt,
                PaymentClientAdapter::toCollection);
    }

    @Override
    public RecordPage<ReflectRefundCommand> listRefunds(String tenantId, LocalDate month, @Nullable String cursor) {
        return listRecords(
                tenantId,
                month,
                "REFUND",
                cursor,
                MonthlyRecordClientResponse::getCompletedAt,
                PaymentClientAdapter::toRefund);
    }

    private <T> RecordPage<T> listRecords(
            String tenantId,
            LocalDate month,
            String recordType,
            @Nullable String cursor,
            Function<MonthlyRecordClientResponse, @Nullable OffsetDateTime> time,
            Function<MonthlyRecordClientResponse, T> mapper) {
        return call(() -> {
            PageResponse<@Nullable MonthlyRecordClientResponse> page =
                    require("본문", client.listMonthlyRecords(tenantId, toMonth(month), recordType, cursor, PAGE_SIZE));
            List<T> records = new ArrayList<>();
            for (MonthlyRecordClientResponse row : require("data", page.data())) {
                MonthlyRecordClientResponse item = require("data[]", row);
                requireSame("지자체", tenantId, item.getTenantId());
                requireSame("정산월", toMonth(month), toMonth(SettlementMonth.of(require("시각", time.apply(item)))));
                records.add(mapper.apply(item));
            }
            String nextCursor = require("page", page.page()).nextCursor();
            // 자리가 나아가지 않으면 같은 묶음을 끝없이 받는다
            if (nextCursor != null && (nextCursor.equals(cursor) || records.isEmpty())) {
                throw new IllegalArgumentException("다음 자리가 나아가지 않습니다");
            }
            return new RecordPage<>(records, nextCursor);
        });
    }

    private static CollectionRecord toCollection(MonthlyRecordClientResponse row) {
        return new CollectionRecord(
                require("paymentId", row.getPaymentId()),
                require("tenantId", row.getTenantId()),
                require("closedAt", row.getClosedAt()),
                new ReflectCollectionCommand.Item(
                        require("paymentItemId", row.getPaymentItemId()),
                        ItemType.valueOf(require("itemType", row.getItemType())),
                        row.getAmount(),
                        row.getCardAmount(),
                        row.getMileageAmount()));
    }

    private static ReflectRefundCommand toRefund(MonthlyRecordClientResponse row) {
        return ReflectRefundCommand.builder()
                .refundId(require("refundId", row.getRefundId()))
                .paymentId(require("paymentId", row.getPaymentId()))
                .paymentItemId(require("paymentItemId", row.getPaymentItemId()))
                .tenantId(require("tenantId", row.getTenantId()))
                .itemType(ItemType.valueOf(require("itemType", row.getItemType())))
                .amount(row.getAmount())
                .cardCancelAmount(row.getCardCancelAmount())
                .mileageRestoreAmount(row.getMileageRestoreAmount())
                .completedAt(require("completedAt", row.getCompletedAt()))
                .source(RecordSource.RECON)
                .build();
    }

    private static <T> T call(Supplier<T> request) {
        try {
            return request.get();
        } catch (RemoteCallException | RestClientException | HttpMessageConversionException e) {
            throw new PaymentUnansweredException("payment의 월 대사 자료를 받지 못했습니다", e);
        } catch (IllegalArgumentException e) {
            throw new PaymentUnansweredException("payment의 월 대사 자료가 계약과 다릅니다", e);
        }
    }

    private static <T> T data(@Nullable ApiResponse<@Nullable T> response) {
        return require("data", response == null ? null : response.data());
    }

    private static <T> T require(String field, @Nullable T value) {
        if (value == null) {
            throw new IllegalArgumentException("값이 없습니다: " + field);
        }
        return value;
    }

    private static void requireSame(String name, String requested, @Nullable String answered) {
        if (!requested.equals(answered)) {
            throw new IllegalArgumentException("다른 " + name + "의 자료가 왔습니다: " + answered);
        }
    }

    private static long toAmount(String field, @Nullable String value) {
        return Long.parseLong(require(field, value));
    }

    private static String toMonth(LocalDate month) {
        return YearMonth.from(month).toString();
    }
}
