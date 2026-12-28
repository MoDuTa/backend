package com.moduta.payment.application.payment;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.payment.application.payment.dto.CreatePaymentCommand;
import com.moduta.payment.application.payment.dto.CreatePaymentResult;
import com.moduta.payment.application.payment.mapper.PaymentResultMapper;
import com.moduta.payment.domain.PaymentErrorCode;
import com.moduta.payment.domain.history.ActorType;
import com.moduta.payment.domain.payment.ItemType;
import com.moduta.payment.domain.payment.Payment;
import com.moduta.payment.domain.payment.PaymentItem;
import com.moduta.payment.domain.payment.PaymentItemRepository;
import com.moduta.payment.domain.payment.PaymentRepository;
import com.moduta.payment.domain.payment.SourceType;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-PAY-05 결제 생성. 원 업무 번호 하나에 결제 하나만 만들고 승인은 하지 않는다. */
@Service
@RequiredArgsConstructor
public class CreatePayment {

    private final PaymentRepository payments;
    private final PaymentItemRepository items;
    private final PaymentStatusRecorder recorder;
    private final PaymentResultMapper mapper;
    private final BusinessNumbers numbers;
    private final DatabaseTime databaseTime;

    /** billing은 응답을 잃으면 같은 번호와 같은 내용으로 다시 부른다. 그때는 처음 결과가 아니라 지금 상태를 답한다. */
    @Transactional
    public CreatePaymentResult execute(CreatePaymentCommand command) {
        LogContext.businessId(command.getSourceId());
        requireItemsOfSource(command);
        Optional<Payment> existing =
                payments.findBySourceTypeAndSourceId(command.getSourceType(), command.getSourceId());
        if (existing.isPresent()) {
            return answerExisting(existing.get(), command);
        }
        int amount = requirePositiveTotal(command);
        OffsetDateTime now = databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
        Payment payment = Payment.create(
                numbers.next(),
                command.getSourceType(),
                command.getSourceId(),
                command.getTenantId(),
                command.getUserId(),
                amount,
                now);
        if (payments.insertIfAbsent(payment) == 0) {
            // 같은 요청이 함께 와서 다른 쪽이 먼저 저장했다
            return answerExisting(
                    payments.findBySourceTypeAndSourceId(command.getSourceType(), command.getSourceId())
                            .orElseThrow(),
                    command);
        }
        List<PaymentItem> created = createItems(payment, command);
        items.insertAll(created);
        recorder.record(payment, null, ActorType.BILLING, now);
        return CreatePaymentResult.created(mapper.toResult(payment, created));
    }

    private List<PaymentItem> createItems(Payment payment, CreatePaymentCommand command) {
        List<PaymentItem> created = new ArrayList<>();
        for (CreatePaymentCommand.Item item : command.getItems()) {
            created.add(PaymentItem.create(
                    numbers.next(),
                    payment,
                    created.size() + 1,
                    item.getItemType(),
                    item.getSourceItemId(),
                    item.getAmount()));
        }
        return created;
    }

    private CreatePaymentResult answerExisting(Payment payment, CreatePaymentCommand command) {
        List<PaymentItem> saved =
                items.findByPaymentIdAndTenantIdOrderByItemSeq(payment.getPaymentId(), payment.getTenantId());
        if (!payment.getUserId().equals(command.getUserId())
                || !payment.getTenantId().equals(command.getTenantId())
                || !hasSameItems(saved, command.getItems())) {
            throw new BusinessException(PaymentErrorCode.PAY_SOURCE_CONFLICT);
        }
        return CreatePaymentResult.existing(mapper.toResult(payment, saved));
    }

    /** 항목은 원 업무 항목 번호로 짝지어 비교한다. 순서만 다른 것은 같은 요청이다. */
    private static boolean hasSameItems(List<PaymentItem> saved, List<CreatePaymentCommand.Item> requested) {
        Map<String, PaymentItem> bySource =
                saved.stream().collect(Collectors.toMap(PaymentItem::getSourceItemId, Function.identity()));
        return saved.size() == requested.size()
                && requested.stream().allMatch(item -> {
                    PaymentItem same = bySource.get(item.getSourceItemId());
                    return same != null
                            && same.getItemType() == item.getItemType()
                            && same.getAmount() == item.getAmount();
                });
    }

    /** 이용권 구매는 이용권 하나, 미납 결제는 미납만 담는다. 같은 원 업무 항목을 두 번 담지 못한다. */
    private static void requireItemsOfSource(CreatePaymentCommand command) {
        List<CreatePaymentCommand.Item> requested = command.getItems();
        boolean isPassPurchase = command.getSourceType() == SourceType.PASS_PURCHASE;
        ItemType expected = isPassPurchase ? ItemType.PASS : ItemType.ARREARS;
        long distinct = requested.stream()
                .map(CreatePaymentCommand.Item::getSourceItemId)
                .distinct()
                .count();
        if (requested.isEmpty()
                || (isPassPurchase && requested.size() > 1)
                || distinct != requested.size()
                || requested.stream().anyMatch(item -> item.getItemType() != expected)) {
            throw new BusinessException(PaymentErrorCode.PAY_INVALID_INPUT);
        }
    }

    private static int requirePositiveTotal(CreatePaymentCommand command) {
        if (command.getItems().stream().anyMatch(item -> item.getAmount() <= 0)) {
            throw new BusinessException(PaymentErrorCode.PAY_AMOUNT_NOT_POSITIVE);
        }
        long total = command.getItems().stream()
                .mapToLong(CreatePaymentCommand.Item::getAmount)
                .sum();
        if (total > Integer.MAX_VALUE) {
            throw new BusinessException(PaymentErrorCode.PAY_INVALID_INPUT);
        }
        return (int) total;
    }
}
