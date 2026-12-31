package com.moduta.settlement.fake;

import com.moduta.settlement.application.collection.dto.ReflectCollectionCommand;
import com.moduta.settlement.application.port.PaymentPort;
import com.moduta.settlement.application.port.PaymentUnansweredException;
import com.moduta.settlement.application.refund.dto.ReflectRefundCommand;
import com.moduta.settlement.domain.RecordSource;
import com.moduta.settlement.domain.monthly.MonthlyTotals;
import com.moduta.settlement.domain.monthly.SettlementMonth;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/** 시험이 넣은 거래로 월 합계와 목록을 답하는 가짜 payment. 목록은 payment와 같은 순서로 두 건씩 나눠 준다. */
public class FakePayment implements PaymentPort {

    private static final int PAGE_SIZE = 2;

    private final List<CollectionRecord> collections = new CopyOnWriteArrayList<>();
    private final List<ReflectRefundCommand> refunds = new CopyOnWriteArrayList<>();
    private final Map<String, MonthlyTotals> wrongTotals = new ConcurrentHashMap<>();
    private final Map<String, Integer> failures = new HashMap<>();
    private final List<String> calls = new CopyOnWriteArrayList<>();

    public synchronized void reset() {
        collections.clear();
        refunds.clear();
        wrongTotals.clear();
        failures.clear();
        calls.clear();
    }

    /** payment에 성공한 결제가 있다. */
    public void hasPaid(ReflectCollectionCommand payment) {
        payment.getItems()
                .forEach(item -> collections.add(new CollectionRecord(
                        payment.getPaymentId(), payment.getTenantId(), payment.getClosedAt(), item)));
    }

    /** payment에 완료된 환불이 있다. */
    public void hasRefunded(ReflectRefundCommand refund) {
        refunds.add(ReflectRefundCommand.builder()
                .refundId(refund.getRefundId())
                .paymentId(refund.getPaymentId())
                .paymentItemId(refund.getPaymentItemId())
                .tenantId(refund.getTenantId())
                .itemType(refund.getItemType())
                .amount(refund.getAmount())
                .cardCancelAmount(refund.getCardCancelAmount())
                .mileageRestoreAmount(refund.getMileageRestoreAmount())
                .completedAt(refund.getCompletedAt())
                .source(RecordSource.RECON)
                .build());
    }

    /** 목록과 관계없이 이 합계로 답한다. */
    public void answersTotals(String tenantId, MonthlyTotals totals) {
        wrongTotals.put(tenantId, totals);
    }

    /**
     * 다음 몇 번은 답하지 않는다.
     *
     * @param call {@code tenants 2026-12-01}, {@code totals 001}, {@code refunds 001} 모양. 이어서 받는 묶음은 {@code collections 001 2}처럼
     *     자리를 붙인다
     */
    public synchronized void fails(String call, int times) {
        failures.put(call, times);
    }

    public long countCalls(String call) {
        return calls.stream().filter(call::equals).count();
    }

    public List<String> calls() {
        return List.copyOf(calls);
    }

    @Override
    public List<String> listTenants(LocalDate month) {
        answer("tenants " + month);
        return Stream.concat(
                        collections.stream()
                                .filter(record -> month.equals(SettlementMonth.of(record.closedAt())))
                                .map(CollectionRecord::tenantId),
                        refunds.stream()
                                .filter(refund -> month.equals(SettlementMonth.of(refund.getCompletedAt())))
                                .map(ReflectRefundCommand::getTenantId))
                .distinct()
                .sorted()
                .toList();
    }

    @Override
    public MonthlyTotals getTotals(String tenantId, LocalDate month) {
        answer("totals " + tenantId);
        MonthlyTotals wrong = wrongTotals.get(tenantId);
        if (wrong != null) {
            return wrong;
        }
        MonthlyTotals totals = MonthlyTotals.ZERO;
        for (CollectionRecord record : collectionsOf(tenantId, month)) {
            ReflectCollectionCommand.Item item = record.item();
            totals = totals.plus(new MonthlyTotals(
                    1, amount(item.amount()), amount(item.cardAmount()), amount(item.mileageAmount()), 0, 0, 0, 0));
        }
        for (ReflectRefundCommand refund : refundsOf(tenantId, month)) {
            totals = totals.plus(new MonthlyTotals(
                    0,
                    0,
                    0,
                    0,
                    1,
                    amount(refund.getAmount()),
                    amount(refund.getCardCancelAmount()),
                    amount(refund.getMileageRestoreAmount())));
        }
        return totals;
    }

    @Override
    public RecordPage<CollectionRecord> listCollections(String tenantId, LocalDate month, @Nullable String cursor) {
        answer("collections " + tenantId + (cursor == null ? "" : " " + cursor));
        return page(collectionsOf(tenantId, month), cursor);
    }

    @Override
    public RecordPage<ReflectRefundCommand> listRefunds(String tenantId, LocalDate month, @Nullable String cursor) {
        answer("refunds " + tenantId + (cursor == null ? "" : " " + cursor));
        return page(refundsOf(tenantId, month), cursor);
    }

    private synchronized void answer(String call) {
        calls.add(call);
        int left = failures.getOrDefault(call, 0);
        if (left > 0) {
            failures.put(call, left - 1);
            throw new PaymentUnansweredException("시험: 답하지 않음", new IllegalStateException(call));
        }
    }

    private List<CollectionRecord> collectionsOf(String tenantId, LocalDate month) {
        return collections.stream()
                .filter(record ->
                        tenantId.equals(record.tenantId()) && month.equals(SettlementMonth.of(record.closedAt())))
                .sorted(Comparator.comparing(
                                (CollectionRecord record) -> record.closedAt().toInstant())
                        .thenComparing(record -> record.item().paymentItemId()))
                .toList();
    }

    private List<ReflectRefundCommand> refundsOf(String tenantId, LocalDate month) {
        return refunds.stream()
                .filter(refund -> tenantId.equals(refund.getTenantId())
                        && month.equals(SettlementMonth.of(refund.getCompletedAt())))
                .toList();
    }

    private static <T> RecordPage<T> page(List<T> all, @Nullable String cursor) {
        int from = cursor == null ? 0 : Integer.parseInt(cursor);
        int until = Math.min(from + PAGE_SIZE, all.size());
        return new RecordPage<>(all.subList(from, until), until < all.size() ? Integer.toString(until) : null);
    }

    private static int amount(@Nullable Integer value) {
        return Objects.requireNonNull(value);
    }
}
