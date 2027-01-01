package com.moduta.billing.application.opscase;

import com.moduta.billing.application.opscase.dto.CaseDetailResult;
import com.moduta.billing.application.opscase.mapper.CaseResultMapper;
import com.moduta.billing.domain.arrears.ArrearsPayment;
import com.moduta.billing.domain.arrears.ArrearsPaymentRepository;
import com.moduta.billing.domain.charge.DiffRefund;
import com.moduta.billing.domain.charge.DiffRefundRepository;
import com.moduta.billing.domain.opscase.BillingOperator;
import com.moduta.billing.domain.opscase.ManualCheckCase;
import com.moduta.billing.domain.opscase.ManualCheckCaseRepository;
import com.moduta.billing.domain.opscase.OpsCaseType;
import com.moduta.billing.domain.pass.PassRefundRepository;
import com.moduta.billing.domain.pass.PurchaseOrder;
import com.moduta.billing.domain.pass.PurchaseOrderRepository;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** F-BIL-21 미결 결제·환불 상태 확인(API-BIL-17). 담당자가 본인에게 배정된 건의 내용과 이력을 본다. 배정이 풀리거나 넘어간 건은 보지 못한다(E3). */
@Service
@RequiredArgsConstructor
public class GetMyCase {

    private final OperatorAccess access;
    private final ManualCheckCaseRepository cases;
    private final PurchaseOrderRepository orders;
    private final ArrearsPaymentRepository arrearsPayments;
    private final PassRefundRepository passRefunds;
    private final DiffRefundRepository diffRefunds;
    private final CaseResultMapper mapper;

    /**
     * 건의 내용과 이력을 한 시점의 자료로 돌려준다.
     *
     * @param loginVersion 로그인 당시의 계정 상태 버전. Gateway가 주지 않았으면 null
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CaseDetailResult execute(String caseId, String operatorId, @Nullable Long loginVersion) {
        BillingOperator operator = access.require(operatorId, loginVersion);
        ManualCheckCase opsCase = OperatorAccess.requireAssigned(cases.find(caseId), operator);
        Optional<Original> original = findOriginal(opsCase);
        return CaseDetailResult.builder()
                .caseId(opsCase.caseId())
                .caseType(opsCase.type().name())
                .targetType(opsCase.target().name())
                .targetId(opsCase.targetId())
                .tenantId(opsCase.tenantId())
                .userId(opsCase.userId())
                .status(opsCase.isClosed() ? "CLOSED" : "OPEN")
                .assignSeq(opsCase.assignSeq())
                .detail(opsCase.detail())
                .paymentId(original.map(Original::paymentId).orElse(null))
                .paymentItemId(original.map(Original::paymentItemId).orElse(null))
                .diffRefund(original.map(Original::diffRefund)
                        .map(mapper::toDiffRefund)
                        .orElse(null))
                .history(cases.findHistory(caseId).stream()
                        .map(mapper::toHistory)
                        .toList())
                .build();
    }

    /** 대상이 가리키는 원 결제 */
    private record Original(
            @Nullable String paymentId,
            @Nullable String paymentItemId,
            @Nullable DiffRefund diffRefund) {

        private static Original of(DiffRefund refund) {
            return new Original(refund.getPaymentId(), refund.getPaymentItemId(), refund);
        }
    }

    /** 저장한 업무를 찾지 못한 결과 불일치 건이면 비어 있다. */
    private Optional<Original> findOriginal(ManualCheckCase opsCase) {
        return switch (opsCase.target()) {
            case ORDER ->
                orders.findById(opsCase.targetId())
                        .map(PurchaseOrder::getPaymentId)
                        .map(paymentId -> new Original(paymentId, null, null));
            case ARREARS_PAYMENT ->
                arrearsPayments
                        .findById(opsCase.targetId())
                        .map(ArrearsPayment::getPaymentId)
                        .map(paymentId -> new Original(paymentId, null, null));
            case PASS_REFUND ->
                passRefunds
                        .findById(opsCase.targetId())
                        .map(refund -> new Original(refund.getPaymentId(), refund.getPaymentItemId(), null));
            case DIFF_REFUND -> findDiffRefund(opsCase).map(Original::of);
            default -> Optional.empty();
        };
    }

    /** 실패 건은 재시작할 때 쓸 정정의 지금 시도를, 결과 불일치 건은 결과가 온 그 시도를 보여 준다. */
    private Optional<DiffRefund> findDiffRefund(ManualCheckCase opsCase) {
        Optional<DiffRefund> target = diffRefunds.findById(opsCase.targetId());
        return opsCase.type() == OpsCaseType.DIFF_REFUND_FAILED
                ? target.flatMap(refund -> diffRefunds.findCurrent(refund.getRentalId(), refund.getRevision()))
                : target;
    }
}
