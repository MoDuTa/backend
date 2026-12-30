package com.moduta.payment.application.payment;

import com.moduta.common.core.response.PageSlice;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.payment.application.DatabaseNow;
import com.moduta.payment.application.payment.dto.ListMyPaymentsCommand;
import com.moduta.payment.application.payment.dto.ListedPaymentResult;
import com.moduta.payment.application.payment.dto.MyPaymentCursor;
import com.moduta.payment.application.payment.mapper.ListedPaymentResultMapper;
import com.moduta.payment.domain.PagePosition;
import com.moduta.payment.domain.QueryPeriod;
import com.moduta.payment.domain.migration.MigratedPayment;
import com.moduta.payment.domain.migration.MigratedPaymentRepository;
import com.moduta.payment.domain.payment.MyPaymentReadRepository;
import com.moduta.payment.domain.payment.MyPaymentReadRepository.ListedPayment;
import com.moduta.payment.domain.payment.Payment;
import com.moduta.payment.domain.payment.PaymentItem;
import com.moduta.payment.domain.payment.PaymentItemRepository;
import com.moduta.payment.domain.payment.PaymentRepository;
import com.moduta.payment.domain.refund.Refund;
import com.moduta.payment.domain.refund.RefundRepository;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-PAY-03 내 결제·환불 내역 조회. 모두타 결제와 옮겨 온 기존 서비스 결제를 최신순으로 합친다(D-PAY-29). */
@Service
@RequiredArgsConstructor
public class ListMyPayments {

    private final MyPaymentReadRepository listed;
    private final PaymentRepository payments;
    private final PaymentItemRepository items;
    private final RefundRepository refunds;
    private final MigratedPaymentRepository migratedPayments;
    private final CursorCodec cursors;
    private final ListedPaymentResultMapper mapper;
    private final DatabaseNow databaseNow;

    /** 다음 쪽 키는 이미 커서로 바꾼 값이다. */
    @Transactional(readOnly = true)
    public PageSlice<ListedPaymentResult, String> execute(ListMyPaymentsCommand command) {
        // 날짜를 넣지 않았으면 비운 채로 비교한다. 채운 날짜로 비교하면 자정을 넘겨 이어 받을 때 거절된다
        @Nullable Object[] conditions = {"API-PAY-03", command.getUserId(), command.getFrom(), command.getTo()};
        MyPaymentCursor after = cursors.decode(command.getCursor(), MyPaymentCursor.class, conditions);
        // 이어 받을 때 기간을 다시 정하면 자정이 지난 뒤 시작일이 밀려 아직 읽지 않은 결제가 빠진다
        QueryPeriod period = after == null
                ? QueryPeriod.ofOptionalDates(command.getFrom(), command.getTo(), databaseNow.get())
                : after.period();
        PageSlice<ListedPayment, MyPaymentCursor> page = PageSlice.of(
                listed.findMine(
                        command.getUserId(), period, after == null ? null : after.position(), command.getSize() + 1),
                command.getSize(),
                payment -> new MyPaymentCursor(period, new PagePosition(payment.listedAt(), payment.paymentId())));
        return new PageSlice<>(
                toResults(command.getUserId(), page.items()), cursors.encode(page.nextKey(), conditions), page.size());
    }

    /** 이번 쪽의 번호로 내용을 읽어 목록의 순서대로 채운다. */
    private List<ListedPaymentResult> toResults(String userId, List<ListedPayment> page) {
        List<String> paymentIds = idsOf(page, false);
        Map<String, Payment> paymentOf = payments.findByUserIdAndPaymentIdIn(userId, paymentIds).stream()
                .collect(Collectors.toMap(Payment::getPaymentId, Function.identity()));
        Map<String, List<PaymentItem>> itemsOf = items.findByPaymentIdInOrderByItemSeq(paymentIds).stream()
                .collect(Collectors.groupingBy(PaymentItem::getPaymentId));
        Map<String, List<Refund>> refundsOf =
                refunds.findByUserIdAndPaymentIdInOrderByAcceptedAtDescRefundIdDesc(userId, paymentIds).stream()
                        .collect(Collectors.groupingBy(Refund::getPaymentId));
        Map<String, MigratedPayment> migratedOf =
                migratedPayments.findByUserIdAndPaymentIdIn(userId, idsOf(page, true)).stream()
                        .collect(Collectors.toMap(MigratedPayment::getPaymentId, Function.identity()));
        return page.stream()
                .map(listedPayment -> {
                    String paymentId = listedPayment.paymentId();
                    return listedPayment.isMigrated()
                            ? mapper.toResult(Objects.requireNonNull(migratedOf.get(paymentId)))
                            : mapper.toResult(
                                    Objects.requireNonNull(paymentOf.get(paymentId)),
                                    listedPayment.listedAt(),
                                    itemsOf.getOrDefault(paymentId, List.of()),
                                    refundsOf.getOrDefault(paymentId, List.of()));
                })
                .toList();
    }

    private static List<String> idsOf(List<ListedPayment> page, boolean isMigrated) {
        return page.stream()
                .filter(listedPayment -> listedPayment.isMigrated() == isMigrated)
                .map(ListedPayment::paymentId)
                .toList();
    }
}
