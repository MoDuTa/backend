package com.moduta.billing.application.pass;

import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand.Completed;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand.Failed;
import com.moduta.billing.application.opscase.RefundCaseRecorder;
import com.moduta.billing.application.opscase.RefundCaseRecorder.Saved;
import com.moduta.billing.application.port.AlertPort;
import com.moduta.billing.application.port.AlertPort.UserAlert;
import com.moduta.billing.application.port.AlertPort.UserAlertType;
import com.moduta.billing.domain.member.MemberRepository;
import com.moduta.billing.domain.opscase.OpsCaseTarget;
import com.moduta.billing.domain.pass.PassOwner;
import com.moduta.billing.domain.pass.PassRefund;
import com.moduta.billing.domain.pass.PassRefundRepository;
import com.moduta.billing.domain.pass.PassRefundRepositoryCustom.Completion;
import com.moduta.billing.domain.pass.PassRefundRepositoryCustom.Rejection;
import com.moduta.billing.domain.pass.PassRefundStatus;
import com.moduta.billing.domain.pass.PassRepository;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.persistence.DatabaseTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-BIL-19 환불 최종 결과 반영(1·3·4단계 이용권 환불, E1). 요청의 응답과 EV-PAY-02·03이 같은 결과를 가져와도 한 번만 반영한다(D-BIL-45).
 *
 * <p>결과가 확정된 환불은 다른 결과가 와도 바꾸지 않는다. 거절로 끝난 뒤에는 시민이 이용권을 다시 쓰거나 새로 환불을 신청했을 수 있다(D-BIL-67).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ApplyPassRefundResult {

    private final MemberRepository members;
    private final PassRefundRepository refunds;
    private final PassRepository passes;
    private final PassRideRecorder rides;
    private final RefundCaseRecorder cases;
    private final AlertPort alerts;
    private final DatabaseTime databaseTime;

    /** 저장한 시도와 맞지 않는 결과는 반영하지 않고 사람이 확인할 건으로 남긴다. */
    @Transactional
    public void execute(ApplyRefundResultCommand result) {
        LogContext.businessId(result.getRefundReasonId());
        Optional<String> userId = refunds.findUserId(result.getRefundReasonId());
        if (userId.isEmpty()) {
            // 시도는 payment에 요청하기 전에 저장하므로 정상이면 오지 않는다
            cases.recordMismatch(OpsCaseTarget.PASS_REFUND, result, null, now());
            return;
        }
        // 대여 확정, 새 환불 신청, 구매와 차례를 세운다
        members.findByIdForUpdate(userId.get());
        PassRefund refund = refunds.findById(result.getRefundReasonId()).orElseThrow();
        OffsetDateTime now = now();
        boolean isApplied = isRequested(refund, result)
                && switch (result.getOutcome()) {
                    case Completed completed -> complete(refund, completed, now);
                    case Failed failed -> reject(refund, failed, result.isFromEvent(), now);
                };
        if (!isApplied) {
            cases.recordMismatch(
                    OpsCaseTarget.PASS_REFUND,
                    result,
                    new Saved(refund.getTenantId(), refund.getUserId(), describe(refund)),
                    now);
        }
    }

    /** 원 결제와 항목, 회원, 지자체, 금액이 모두 맞는지. payment가 주지 않은 값은 보지 않는다. */
    private static boolean isRequested(PassRefund refund, ApplyRefundResultCommand result) {
        return refund.getPaymentId().equals(result.getPaymentId())
                && refund.getPaymentItemId().equals(result.getPaymentItemId())
                && (result.getUserId() == null || result.getUserId().equals(refund.getUserId()))
                && (result.getTenantId() == null || result.getTenantId().equals(refund.getTenantId()))
                && (!(result.getOutcome() instanceof Completed completed) || completed.isRefundOf(refund.getAmount()));
    }

    /**
     * 1단계. 이용권을 환불로 끝낸다.
     *
     * @return 반영했거나 이미 반영한 결과인지. 거절로 끝난 환불이면 false
     */
    private boolean complete(PassRefund refund, Completed completed, OffsetDateTime now) {
        if (refund.getStatus() != PassRefundStatus.CHECKING) {
            return refund.getStatus() == PassRefundStatus.COMPLETED;
        }
        requireChanged(
                refunds.completeIfChecking(
                        refund.getRefundAttemptId(),
                        new Completion(
                                completed.paymentRefundId(),
                                completed.cardCancelAmount(),
                                completed.mileageRestoreAmount(),
                                completed.completedAt())),
                refund);
        requireChanged(passes.refundIfRefunding(refund.getPassId(), completed.completedAt()), refund);
        rides.recordHeldAsRefunded(refund.getPassId(), new PassOwner(refund.getUserId(), refund.getTenantId()), now);
        alert(
                UserAlertType.BIL_PASS_REFUND_COMPLETED,
                refund,
                now,
                Map.of(
                        "passId", refund.getPassId(),
                        "amount", refund.getAmount(),
                        "cardCancelAmount", completed.cardCancelAmount(),
                        "mileageRestoreAmount", completed.mileageRestoreAmount()));
        return true;
    }

    /**
     * 3단계. 이용권을 발급 상태로 돌리고 보관한 대여를 유효 사용으로 되살린다. 신청의 응답으로 바로 알 수 있는 거절은 알리지 않는다(D-BIL-47).
     *
     * <p>이벤트로 온 거절은 늘 알린다. 신청을 처리하던 pod가 멈춰 시민이 아무 답도 받지 못했을 수 있다(D-BIL-67).
     *
     * @return 반영했거나 이미 반영한 결과인지. 완료로 끝난 환불이면 false
     */
    private boolean reject(PassRefund refund, Failed failed, boolean isFromEvent, OffsetDateTime now) {
        if (refund.getStatus() != PassRefundStatus.CHECKING) {
            return refund.getStatus() == PassRefundStatus.REJECTED;
        }
        boolean isGuided = refunds.rejectIfChecking(
                        refund.getRefundAttemptId(), new Rejection(failed.paymentRefundId(), failed.failReason(), now))
                .orElseThrow(() -> notChanged(refund));
        requireChanged(passes.restoreIfRefunding(refund.getPassId()), refund);
        rides.recordHeldAsUsed(refund.getPassId(), now);
        log.warn("이용권 환불이 거절됐습니다. 환불 시도 {}, 사유 {}", refund.getRefundAttemptId(), failed.failReason());
        if (isGuided || isFromEvent) {
            alert(
                    UserAlertType.BIL_PASS_REFUND_FAILED,
                    refund,
                    now,
                    Map.of("passId", refund.getPassId(), "failReason", failed.failReason()));
        }
        return true;
    }

    private void alert(UserAlertType type, PassRefund refund, OffsetDateTime now, Map<String, ?> params) {
        alerts.requestUserAlert(new UserAlert(
                type,
                refund.getUserId(),
                refund.getTenantId(),
                refund.getRefundAttemptId(),
                refund.getPassId(),
                now,
                params));
    }

    private static Map<String, Object> describe(PassRefund refund) {
        return Map.of(
                "paymentId", refund.getPaymentId(),
                "paymentItemId", refund.getPaymentItemId(),
                "passId", refund.getPassId(),
                "tenantId", refund.getTenantId(),
                "status", refund.getStatus().name(),
                "amount", refund.getAmount());
    }

    /** 회원 행을 잡고 있어 바뀌지 않을 수 없다. 일부만 바꾸면 환불한 이용권을 계속 쓸 수 있으므로 모두 되돌린다. */
    private static void requireChanged(int changed, PassRefund refund) {
        if (changed != 1) {
            throw notChanged(refund);
        }
    }

    private static IllegalStateException notChanged(PassRefund refund) {
        return new IllegalStateException("이용권 환불의 결과를 반영하지 못했습니다: " + refund.getRefundAttemptId());
    }

    /** 잠금을 기다린 뒤의 시각 */
    private OffsetDateTime now() {
        return databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }
}
