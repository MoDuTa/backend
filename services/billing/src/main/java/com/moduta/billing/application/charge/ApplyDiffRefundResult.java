package com.moduta.billing.application.charge;

import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand.Completed;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand.Failed;
import com.moduta.billing.application.port.AlertPort;
import com.moduta.billing.application.port.AlertPort.OpsAlert;
import com.moduta.billing.application.port.AlertPort.OpsAlertType;
import com.moduta.billing.application.port.AlertPort.UserAlert;
import com.moduta.billing.application.port.AlertPort.UserAlertType;
import com.moduta.billing.domain.arrears.ArrearsRepository;
import com.moduta.billing.domain.charge.ChargeCorrectionRepository;
import com.moduta.billing.domain.charge.DiffRefund;
import com.moduta.billing.domain.charge.DiffRefundRepository;
import com.moduta.billing.domain.charge.DiffRefundRepositoryCustom.Completion;
import com.moduta.billing.domain.charge.DiffRefundRepositoryCustom.Failure;
import com.moduta.billing.domain.charge.DiffRefundStatus;
import com.moduta.billing.domain.charge.RentalChargeRepository;
import com.moduta.billing.domain.member.MemberRepository;
import com.moduta.billing.domain.opscase.OpsCase;
import com.moduta.billing.domain.opscase.OpsCaseRepository;
import com.moduta.billing.domain.opscase.OpsCaseTarget;
import com.moduta.billing.domain.opscase.OpsCaseType;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-BIL-19 환불 최종 결과 반영(2·3단계 차액 환불, E1). 요청의 응답과 EV-PAY-02·03이 같은 결과를 가져와도 한 번만 반영한다(D-BIL-45).
 *
 * <p>실패가 확정되면 정정한 금액을 유지하고 사람이 확인한다. 실패로 남긴 시도가 늦게 완료되면 완료로 바꾼다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ApplyDiffRefundResult {

    private final MemberRepository members;
    private final DiffRefundRepository diffRefunds;
    private final ChargeCorrectionRepository corrections;
    private final ArrearsRepository arrears;
    private final RentalChargeRepository charges;
    private final OpsCaseRepository opsCases;
    private final AlertPort alerts;
    private final BusinessNumbers numbers;
    private final DatabaseTime databaseTime;

    /** 저장한 시도와 맞지 않는 결과는 반영하지 않고 사람이 확인할 건으로 남긴다. */
    @Transactional
    public void execute(ApplyRefundResultCommand result) {
        LogContext.businessId(result.getRefundReasonId());
        Optional<String> userId = diffRefunds.findUserId(result.getRefundReasonId());
        if (userId.isEmpty()) {
            // 시도는 payment에 요청하기 전에 저장하므로 정상이면 오지 않는다
            openMismatch(result, null, null, now());
            return;
        }
        // 다른 정정, 납부, 탈퇴와 차례를 세운다
        members.findByIdForUpdate(userId.get());
        DiffRefund refund = diffRefunds.findById(result.getRefundReasonId()).orElseThrow();
        OffsetDateTime now = now();
        boolean isApplied = isRequested(refund, userId.get(), result)
                && switch (result.getOutcome()) {
                    case Completed completed -> complete(refund, userId.get(), completed, now);
                    case Failed failed -> fail(refund, userId.get(), failed, now);
                };
        if (!isApplied) {
            openMismatch(result, refund, userId.get(), now);
        }
    }

    /** 원 결제와 항목, 회원, 지자체, 금액이 모두 맞는지. payment가 주지 않은 값은 보지 않는다. */
    private static boolean isRequested(DiffRefund refund, String userId, ApplyRefundResultCommand result) {
        return refund.getPaymentId().equals(result.getPaymentId())
                && refund.getPaymentItemId().equals(result.getPaymentItemId())
                && (result.getUserId() == null || result.getUserId().equals(userId))
                && (result.getTenantId() == null || result.getTenantId().equals(refund.getTenantId()))
                && (!(result.getOutcome() instanceof Completed completed) || completed.isRefundOf(refund.getAmount()));
    }

    /**
     * 2단계. 정정을 완료로 끝내고 돌려준 금액을 더한다.
     *
     * @return 반영했거나 이미 반영한 결과인지. 정정의 지금 시도가 아니면 false
     */
    private boolean complete(DiffRefund refund, String userId, Completed completed, OffsetDateTime now) {
        if (refund.getStatus() == DiffRefundStatus.COMPLETED) {
            return true;
        }
        if (corrections.refundIfCurrent(refund, completed.completedAt()) == 0) {
            return false;
        }
        requireChanged(
                diffRefunds.completeIfNotCompleted(
                        refund.getRefundReasonId(),
                        new Completion(
                                completed.paymentRefundId(),
                                completed.cardCancelAmount(),
                                completed.mileageRestoreAmount(),
                                completed.completedAt())),
                refund);
        requireChanged(arrears.addRefundedIfRequested(refund.getRentalId(), refund.getAmount()), refund);
        opsCases.closeDiffRefundFailures(refund.getRentalId(), refund.getRevision(), now);
        if (!charges.isOfWithdrawnUser(refund.getRentalId())) {
            alerts.requestUserAlert(new UserAlert(
                    UserAlertType.BIL_DIFF_REFUND_COMPLETED,
                    userId,
                    refund.getTenantId(),
                    refund.getRefundReasonId(),
                    refund.getRentalId(),
                    now,
                    Map.of(
                            "rentalId", refund.getRentalId(),
                            "refundAmount", refund.getAmount(),
                            "cardCancelAmount", completed.cardCancelAmount(),
                            "mileageRestoreAmount", completed.mileageRestoreAmount())));
        }
        return true;
    }

    /**
     * 3단계. 정정한 금액은 그대로 두고 수동 확인으로 남긴다. 배정된 담당자에게 알리므로 ROOT에는 알리지 않는다(D-BIL-42).
     *
     * @return 반영했거나 이미 반영한 결과인지. 이미 완료했거나 정정의 지금 시도가 아니면 false
     */
    private boolean fail(DiffRefund refund, String userId, Failed failed, OffsetDateTime now) {
        if (refund.getStatus() == DiffRefundStatus.FAILED) {
            return true;
        }
        if (refund.getStatus() == DiffRefundStatus.COMPLETED || corrections.requireManualIfWaiting(refund) == 0) {
            return false;
        }
        requireChanged(
                diffRefunds.failIfOpen(
                        refund.getRefundReasonId(),
                        new Failure(failed.paymentRefundId(), failed.failReason(), failed.declineReason(), now)),
                refund);
        // 실패 사유는 시도에 저장했으므로 건에 다시 담지 않는다
        opsCases.insertIfAbsent(new OpsCase(
                numbers.next(),
                OpsCaseType.DIFF_REFUND_FAILED,
                OpsCaseTarget.DIFF_REFUND,
                refund.getRefundReasonId(),
                refund.getTenantId(),
                userId,
                null,
                now));
        log.error("차액 환불이 실패해 사람이 확인해야 합니다. 환불 사유 {}, 사유 {}", refund.getRefundReasonId(), failed.failReason());
        return true;
    }

    /** E1. 상태는 그대로 두고 담당자가 원거래를 대조하게 한다. */
    private void openMismatch(
            ApplyRefundResultCommand result, @Nullable DiffRefund refund, @Nullable String userId, OffsetDateTime now) {
        @Nullable String tenantId = refund == null ? result.getTenantId() : refund.getTenantId();
        Map<String, @Nullable Object> detail = new LinkedHashMap<>();
        detail.put("received", describe(result));
        detail.put("saved", refund == null ? null : describe(refund));
        String caseId = numbers.next();
        int inserted = opsCases.insertIfAbsent(new OpsCase(
                caseId,
                OpsCaseType.RESULT_MISMATCH,
                OpsCaseTarget.DIFF_REFUND,
                result.getRefundReasonId(),
                tenantId,
                userId == null ? result.getUserId() : userId,
                detail,
                now));
        if (inserted == 0) {
            return;
        }
        log.error("환불 결과가 저장한 것과 맞지 않아 반영하지 않았습니다. 환불 사유 {}", result.getRefundReasonId());
        alerts.requestOpsAlert(new OpsAlert(
                OpsAlertType.BIL_REFUND_RESULT_MISMATCH,
                tenantId,
                caseId,
                result.getRefundReasonId(),
                now,
                Map.of(
                        "caseType", OpsCaseType.RESULT_MISMATCH.name(),
                        "targetType", OpsCaseTarget.DIFF_REFUND.name())));
    }

    private static Map<String, @Nullable Object> describe(ApplyRefundResultCommand result) {
        Map<String, @Nullable Object> received = new LinkedHashMap<>();
        received.put("paymentId", result.getPaymentId());
        received.put("paymentItemId", result.getPaymentItemId());
        received.put("userId", result.getUserId());
        received.put("tenantId", result.getTenantId());
        switch (result.getOutcome()) {
            case Completed completed -> {
                received.put("status", DiffRefundStatus.COMPLETED.name());
                received.put("paymentRefundId", completed.paymentRefundId());
                received.put("amount", completed.amount());
                received.put("cardCancelAmount", completed.cardCancelAmount());
                received.put("mileageRestoreAmount", completed.mileageRestoreAmount());
                received.put("completedAt", completed.completedAt().toString());
            }
            case Failed failed -> {
                received.put("status", DiffRefundStatus.FAILED.name());
                received.put("paymentRefundId", failed.paymentRefundId());
                received.put("failReason", failed.failReason());
                received.put("declineReason", failed.declineReason());
            }
        }
        return received;
    }

    private static Map<String, Object> describe(DiffRefund refund) {
        return Map.of(
                "paymentId", refund.getPaymentId(),
                "paymentItemId", refund.getPaymentItemId(),
                "tenantId", refund.getTenantId(),
                "status", refund.getStatus().name(),
                "amount", refund.getAmount());
    }

    /** 회원 행을 잡고 있어 바뀌지 않을 수 없다. 일부만 바꾸면 돌려준 금액이 어긋나므로 모두 되돌린다. */
    private static void requireChanged(int changed, DiffRefund refund) {
        if (changed != 1) {
            throw new IllegalStateException("차액 환불의 결과를 반영하지 못했습니다: " + refund.getRefundReasonId());
        }
    }

    /** 잠금을 기다린 뒤의 시각 */
    private OffsetDateTime now() {
        return databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }
}
