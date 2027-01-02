package com.moduta.settlement.application.closing;

import com.moduta.settlement.application.collection.ReflectCollection;
import com.moduta.settlement.application.collection.dto.ReflectCollectionCommand;
import com.moduta.settlement.application.port.PaymentPort;
import com.moduta.settlement.application.port.PaymentPort.CollectionRecord;
import com.moduta.settlement.application.port.PaymentPort.RecordPage;
import com.moduta.settlement.application.refund.ReflectRefund;
import com.moduta.settlement.application.refund.RefundRecorder;
import com.moduta.settlement.application.refund.dto.ReflectRefundCommand;
import com.moduta.settlement.domain.RecordSource;
import com.moduta.settlement.domain.SplitAmount;
import com.moduta.settlement.domain.collection.CollectionItem;
import com.moduta.settlement.domain.collection.CollectionItemRepository;
import com.moduta.settlement.domain.monthly.HoldDetail;
import com.moduta.settlement.domain.monthly.HoldDetail.Kind;
import com.moduta.settlement.domain.refund.PendingRefundRepository;
import com.moduta.settlement.domain.refund.Refund;
import com.moduta.settlement.domain.refund.RefundItemRepository;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-SET-03 3단계. 한 지자체·달의 payment 항목 목록과 대조해 빠진 수납과 환불을 이벤트와 같은 규칙으로 반영한다(D-SET-10).
 *
 * <p>이미 있는 항목은 값이 달라도 고치지 않고, 확인할 항목으로 돌려준다. 중간에 답을 받지 못해도 받은 데까지는 반영한 채로 둔다.
 */
@Component
@RequiredArgsConstructor
class MissingRecordFiller {

    /** 보류 내용에 담을 만큼과, 넘쳤는지 알 수 있게 하나 더 모은다. */
    private static final int MAX_FOUND = HoldDetail.MAX_ITEMS + 1;

    private final PaymentPort payment;
    private final ReflectCollection reflectCollection;
    private final ReflectRefund reflectRefund;
    private final RefundRecorder refundRecorder;
    private final CollectionItemRepository collections;
    private final RefundItemRepository refunds;
    private final PendingRefundRepository pendingRefunds;
    private final TransactionTemplate transaction;

    /**
     * 빠진 것을 채운다. 수납을 먼저 채워야 그 환불이 대기로 가지 않는다.
     *
     * @return 값이 다르거나 payment에 없는 항목
     */
    List<HoldDetail.Item> fill(ClosingTarget target) {
        List<HoldDetail.Item> found = new ArrayList<>();
        fillCollections(target, found);
        releaseWaitingRefunds(target);
        fillRefunds(target, found);
        return found;
    }

    private void fillCollections(ClosingTarget target, List<HoldDetail.Item> found) {
        Set<String> listed = new HashSet<>();
        List<CollectionRecord> missing = new ArrayList<>();
        @Nullable String cursor = null;
        do {
            RecordPage<CollectionRecord> page =
                    payment.listCollections(target.getTenantId(), target.getMonth(), cursor);
            List<String> ids = page.records().stream()
                    .map(record -> record.item().paymentItemId())
                    .toList();
            Map<String, CollectionItem> saved = byId(collections.findAll(ids), CollectionItem::paymentItemId);
            for (CollectionRecord record : page.records()) {
                CollectionItem own = saved.get(record.item().paymentItemId());
                if (own == null) {
                    missing.add(record);
                } else if (!isSame(own, record)) {
                    add(found, HoldDetail.Item.of(own, Kind.VALUE_DIFFERENT));
                }
            }
            reflectCollections(target, takeWhole(missing, page));
            listed.addAll(ids);
            cursor = page.nextCursor();
        } while (cursor != null);

        List<String> unlisted = findUnlisted(collections.findIds(target.getTenantId(), target.getMonth()), listed);
        Map<String, CollectionItem> own = byId(collections.findAll(unlisted), CollectionItem::paymentItemId);
        for (String id : unlisted) {
            CollectionItem item = own.get(id);
            if (item != null) {
                add(found, HoldDetail.Item.of(item, Kind.NOT_IN_PAYMENT));
            }
        }
    }

    /**
     * 항목을 모두 받은 결제의 것만 꺼낸다. 목록은 결제 종료 시각 순서라(API-PAY-12) 이 묶음의 마지막 항목과 시각이 같은 결제만 다음 묶음에 항목이 더 있을 수 있다.
     */
    private static List<CollectionRecord> takeWhole(List<CollectionRecord> missing, RecordPage<CollectionRecord> page) {
        Predicate<CollectionRecord> isWhole = record -> page.nextCursor() == null
                || !record.closedAt().isEqual(page.records().getLast().closedAt());
        List<CollectionRecord> whole = missing.stream().filter(isWhole).toList();
        missing.removeIf(isWhole);
        return whole;
    }

    /** 결제 하나를 한 트랜잭션으로 반영한다(D-SET-22). 그 항목을 기다리던 환불도 함께 반영된다. */
    private void reflectCollections(ClosingTarget target, List<CollectionRecord> missing) {
        Map<String, List<CollectionRecord>> byPayment = missing.stream()
                .collect(Collectors.groupingBy(CollectionRecord::paymentId, LinkedHashMap::new, Collectors.toList()));
        for (List<CollectionRecord> records : byPayment.values()) {
            CollectionRecord first = records.getFirst();
            target.addFilledCollections(reflectCollection.execute(ReflectCollectionCommand.builder()
                    .paymentId(first.paymentId())
                    .tenantId(first.tenantId())
                    .closedAt(first.closedAt())
                    .items(records.stream().map(CollectionRecord::item).toList())
                    .source(RecordSource.RECON)
                    .build()));
        }
    }

    /** 원 수납을 이미 반영했는데도 대기로 남은 환불을 꺼낸다(ERD 3.5). 평소에는 없다. */
    private void releaseWaitingRefunds(ClosingTarget target) {
        for (String paymentItemId : pendingRefunds.findReflectedOrigins(target.getTenantId(), target.getMonth())) {
            transaction.executeWithoutResult(status -> {
                collections.lockOrigins(List.of(paymentItemId));
                refundRecorder.recordWaiting(List.of(paymentItemId));
            });
        }
    }

    private void fillRefunds(ClosingTarget target, List<HoldDetail.Item> found) {
        Set<String> listed = new HashSet<>();
        @Nullable String cursor = null;
        do {
            RecordPage<ReflectRefundCommand> page =
                    payment.listRefunds(target.getTenantId(), target.getMonth(), cursor);
            List<String> ids = page.records().stream()
                    .map(ReflectRefundCommand::getRefundId)
                    .toList();
            Map<String, Refund> saved = byId(refunds.findAllWithPending(ids), Refund::refundId);
            for (ReflectRefundCommand record : page.records()) {
                Refund own = saved.get(record.getRefundId());
                if (own == null) {
                    if (reflectRefund.execute(record)) {
                        target.addFilledRefunds(1);
                    }
                } else if (!isSame(own, record)) {
                    add(found, HoldDetail.Item.of(own, Kind.VALUE_DIFFERENT));
                }
            }
            listed.addAll(ids);
            cursor = page.nextCursor();
        } while (cursor != null);

        List<String> unlisted =
                findUnlisted(refunds.findIdsWithPending(target.getTenantId(), target.getMonth()), listed);
        Map<String, Refund> own = byId(refunds.findAllWithPending(unlisted), Refund::refundId);
        for (String id : unlisted) {
            Refund refund = own.get(id);
            if (refund != null) {
                add(found, HoldDetail.Item.of(refund, Kind.NOT_IN_PAYMENT));
            }
        }
    }

    private static List<String> findUnlisted(List<String> own, Set<String> listed) {
        return own.stream().filter(id -> !listed.contains(id)).limit(MAX_FOUND).toList();
    }

    private static boolean isSame(CollectionItem own, CollectionRecord record) {
        ReflectCollectionCommand.Item item = record.item();
        return SplitAmount.of(item.amount(), item.cardAmount(), item.mileageAmount())
                .map(amount -> CollectionItem.create(
                        item.paymentItemId(),
                        record.paymentId(),
                        record.tenantId(),
                        item.itemType(),
                        record.closedAt(),
                        amount,
                        RecordSource.RECON))
                .filter(own::hasSameContent)
                .isPresent();
    }

    private static boolean isSame(Refund own, ReflectRefundCommand record) {
        return SplitAmount.of(record.getAmount(), record.getCardCancelAmount(), record.getMileageRestoreAmount())
                .map(record::toRefund)
                .filter(own::hasSameContent)
                .isPresent();
    }

    private static void add(List<HoldDetail.Item> found, HoldDetail.Item item) {
        if (found.size() < MAX_FOUND) {
            found.add(item);
        }
    }

    private static <T> Map<String, T> byId(List<T> rows, Function<T, String> id) {
        return rows.stream().collect(Collectors.toMap(id, Function.identity()));
    }
}
