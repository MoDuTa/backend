package com.moduta.billing.application.arrears;

import com.moduta.billing.application.arrears.dto.ArrearsPaymentResult;
import com.moduta.billing.application.arrears.dto.PayArrearsCommand;
import com.moduta.billing.application.arrears.mapper.ArrearsResultMapper;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.billing.domain.arrears.Arrears;
import com.moduta.billing.domain.arrears.ArrearsPayment;
import com.moduta.billing.domain.arrears.ArrearsPaymentItem;
import com.moduta.billing.domain.arrears.ArrearsPaymentRepository;
import com.moduta.billing.domain.arrears.ArrearsRepository;
import com.moduta.billing.domain.member.MemberRepository;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-BIL-06 미납 요금 납부. 대상과 금액을 미납 결제 요청으로 먼저 저장한 뒤 payment에 결제를 만들게 하고, 결제 결과는 F-BIL-18이 반영한다.
 *
 * <p>미납 하나는 진행 중인 결제 하나에만 들어간다. 지자체 상태는 보지 않아 운영이 끝난 지자체의 미납도 낼 수 있다.
 */
@Service
@RequiredArgsConstructor
public class PayArrears {

    private final MemberRepository members;
    private final ArrearsRepository arrears;
    private final ArrearsPaymentRepository payments;
    private final RequestArrearsPayment requestArrearsPayment;
    private final ArrearsResultMapper mapper;
    private final BusinessNumbers numbers;
    private final DatabaseTime databaseTime;
    private final TransactionTemplate transaction;
    private final ApplicationEventPublisher events;

    public ArrearsPaymentResult execute(PayArrearsCommand command) {
        Accepted accepted = transaction.execute(status -> accept(command));
        LogContext.businessId(accepted.requestId());
        requestPayment(accepted.requestId());
        ArrearsPayment payment = payments.findById(accepted.requestId()).orElseThrow();
        return mapper.toPaymentResult(payment, payments.findItems(accepted.requestId()), accepted.isCreated());
    }

    /** 답을 받지 못했거나 받은 답을 저장하지 못했으면, 이번 요청이 오류로 끝나더라도 응답과 따로 다시 요청하게 한다(E4). */
    private void requestPayment(String requestId) {
        boolean isConfirmed = false;
        try {
            isConfirmed = requestArrearsPayment.execute(requestId);
        } finally {
            if (!isConfirmed) {
                events.publishEvent(new RequestArrearsPayment.Unconfirmed(requestId));
            }
        }
    }

    /**
     * 2단계와 3단계 앞부분. 회원 행을 잡아 다른 납부, 결제 결과 반영, 미납 등록과 차례를 세우고 요청을 저장한다.
     *
     * <p>같은 요청인지를 대상보다 먼저 본다. 그사이 납부가 끝났어도 처음 시도의 결과를 답한다(A1).
     */
    private Accepted accept(PayArrearsCommand command) {
        members.insertIfAbsent(command.getUserId());
        members.findByIdForUpdate(command.getUserId());
        Optional<ArrearsPayment> first = payments.findByRequestKey(command.getUserId(), command.getRequestKey());
        if (first.isPresent()) {
            return new Accepted(requireSameRequest(first.get(), command), false);
        }
        List<Arrears> targets = findTargets(command);
        Optional<String> activeId = targets.stream()
                .map(Arrears::getActiveRequestId)
                .filter(Objects::nonNull)
                .findFirst();
        if (activeId.isEmpty()) {
            return new Accepted(create(command, targets), true);
        }
        requireSameTargets(activeId.get(), targets);
        // 이 시도가 끝난 뒤 같은 요청이 다시 와도 새 결제를 만들지 않고 이 시도의 결과를 답한다
        payments.linkRequestKey(activeId.get(), command.getUserId(), command.getRequestKey());
        return new Accepted(activeId.get(), false);
    }

    /** 고른 것 가운데 하나라도 낼 수 없으면 거절한다(E1). 다른 회원의 미납인지는 드러내지 않는다. */
    private List<Arrears> findTargets(PayArrearsCommand command) {
        @Nullable List<String> arrearsIds = command.getArrearsIds();
        List<Arrears> targets = arrearsIds == null
                ? arrears.findUnpaid(command.getUserId(), command.getTenantId())
                : arrears.findUnpaidIn(command.getUserId(), command.getTenantId(), arrearsIds);
        if (targets.isEmpty() || (arrearsIds != null && targets.size() != arrearsIds.size())) {
            throw new BusinessException(BillingErrorCode.BIL_ARREARS_INVALID_TARGET);
        }
        return targets;
    }

    private String create(PayArrearsCommand command, List<Arrears> targets) {
        OffsetDateTime now = databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
        ArrearsPayment payment = ArrearsPayment.create(
                numbers.next(), command.getUserId(), command.getTenantId(), command.getRequestKey(), targets, now);
        payments.insert(payment, targets);
        for (Arrears target : targets) {
            if (arrears.claimIfPayable(target.getArrearsId(), payment.getRequestId()) != 1) {
                throw new IllegalStateException("회원 행을 잡은 사이 미납이 바뀌었습니다: " + target.getArrearsId());
            }
        }
        return payment.getRequestId();
    }

    /** 미납을 정하지 않은 요청은 그사이 미납이 달라져도 같은 요청이다. */
    private String requireSameRequest(ArrearsPayment first, PayArrearsCommand command) {
        @Nullable List<String> arrearsIds = command.getArrearsIds();
        if (!first.getTenantId().equals(command.getTenantId())
                || (arrearsIds != null && !findTargetIds(first.getRequestId()).equals(Set.copyOf(arrearsIds)))) {
            throw new BusinessException(BillingErrorCode.BIL_KEY_CONFLICT);
        }
        return first.getRequestId();
    }

    /** 결제 중인 시도 하나의 대상 전체와 같아야 그 시도를 이어서 안내한다(A1). 일부만 겹치면 거절한다(E2). */
    private void requireSameTargets(String activeId, List<Arrears> targets) {
        Set<String> targetIds = targets.stream().map(Arrears::getArrearsId).collect(Collectors.toSet());
        if (!findTargetIds(activeId).equals(targetIds)) {
            throw new BusinessException(BillingErrorCode.BIL_ARREARS_PAYMENT_IN_PROGRESS);
        }
    }

    private Set<String> findTargetIds(String requestId) {
        return payments.findItems(requestId).stream()
                .map(ArrearsPaymentItem::getArrearsId)
                .collect(Collectors.toSet());
    }

    /** @param isCreated 이번 요청으로 시도를 만들었는지 */
    private record Accepted(String requestId, boolean isCreated) {}
}
