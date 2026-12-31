package com.moduta.billing.application.charge;

import com.moduta.billing.application.pass.PassRideRecorder;
import com.moduta.billing.application.port.AlertPort;
import com.moduta.billing.application.port.AlertPort.OpsAlert;
import com.moduta.billing.application.port.AlertPort.OpsAlertType;
import com.moduta.billing.application.port.AlertPort.UserAlert;
import com.moduta.billing.application.port.AlertPort.UserAlertType;
import com.moduta.billing.application.port.ChargeEventPort;
import com.moduta.billing.application.port.ChargeEventPort.ProcessedCharge;
import com.moduta.billing.domain.arrears.Arrears;
import com.moduta.billing.domain.arrears.ArrearsRepository;
import com.moduta.billing.domain.charge.ChargeCorrection;
import com.moduta.billing.domain.charge.ChargeCorrectionRepository;
import com.moduta.billing.domain.charge.ChargeRejectReason;
import com.moduta.billing.domain.charge.ChargeRevision;
import com.moduta.billing.domain.charge.ChargeRevisionContent;
import com.moduta.billing.domain.charge.ChargeRevisionRepository;
import com.moduta.billing.domain.charge.DiffRefund;
import com.moduta.billing.domain.charge.DiffRefundRepository;
import com.moduta.billing.domain.charge.PreviousRevision;
import com.moduta.billing.domain.charge.RentalCharge;
import com.moduta.billing.domain.charge.RentalChargeRepository;
import com.moduta.billing.domain.member.MemberRepository;
import com.moduta.billing.domain.opscase.OpsCase;
import com.moduta.billing.domain.opscase.OpsCaseRepository;
import com.moduta.billing.domain.opscase.OpsCaseTarget;
import com.moduta.billing.domain.opscase.OpsCaseType;
import com.moduta.common.core.number.BusinessNumbers;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 요금 정정 하나를 반영하거나 최종 거절한다(F-BIL-12 1~5단계, E2, E3). 바로 반영할 때와 보관했다가 반영할 때 함께 쓴다.
 *
 * <p>회원 행을 잡은 뒤, 그 미납의 결제를 확인 중이 아닐 때 부른다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChargeCorrector {

    private final MemberRepository members;
    private final RentalChargeRepository charges;
    private final ChargeRevisionRepository revisions;
    private final ArrearsRepository arrears;
    private final ChargeCorrectionRepository corrections;
    private final DiffRefundRepository diffRefunds;
    private final PassRideRecorder rides;
    private final OpsCaseRepository opsCases;
    private final ChargeEventPort chargeEvents;
    private final AlertPort alerts;
    private final BusinessNumbers numbers;

    /** 정정을 반영한다. 반영할 수 없으면 최종 거절한다. */
    public void correct(RentalCharge charge, ChargeRevisionContent content, OffsetDateTime now) {
        PreviousRevision previous = PreviousRevision.of(charge);
        Optional<Reduction> reduction = findReduction(charge, content);
        Optional<ChargeRejectReason> rejectReason =
                previous.findRejectReason(content).or(() -> reduction.flatMap(Reduction::findRejectReason));
        if (rejectReason.isPresent()) {
            reject(charge, previous, content, rejectReason.get(), now);
            return;
        }
        ChargeRevision applied = ChargeRevision.applied(content, now);
        save(applied, now);
        requireChanged(charges.correctIfNewer(applied), content);
        reduction.ifPresent(found -> reduce(found, content, now));
        if (content.isNoChargeEnd()) {
            rides.recordInvalid(content.rentalId(), now);
        }
        chargeEvents.publishProcessed(ProcessedCharge.of(charge, applied));
        reduction.ifPresent(found -> alertCorrected(found.correction(), now));
    }

    /**
     * E2, E3. 청구액과 반영한 차수는 그대로 두고, 같은 정정이 다시 오면 저장한 사유로 답한다.
     *
     * @param previous 정정과 비교한 앞 차수. 운영자가 거절한 까닭을 볼 수 있게 확인 건에 남긴다
     */
    public void reject(
            RentalCharge charge,
            PreviousRevision previous,
            ChargeRevisionContent content,
            ChargeRejectReason reason,
            OffsetDateTime now) {
        ChargeRevision rejected = ChargeRevision.rejected(content, reason, now);
        save(rejected, now);
        chargeEvents.publishProcessed(ProcessedCharge.of(charge, rejected));
        String caseId = numbers.next();
        int inserted = opsCases.insertIfAbsent(new OpsCase(
                caseId,
                OpsCaseType.CORRECTION_REJECTED,
                OpsCaseTarget.CHARGE_REVISION,
                content.rentalId() + ":" + content.revision(),
                charge.getTenantId(),
                charge.getUserId(),
                Map.of(
                        "rejectReason",
                        reason.name(),
                        "received",
                        Map.of(
                                "tenantId", content.tenantId(),
                                "amount", content.amount(),
                                "endReason", content.endReason()),
                        "saved",
                        Map.of(
                                "revision", previous.revision(),
                                "amount", previous.amount(),
                                "endReason", previous.endReason())),
                now));
        if (inserted == 0) {
            return;
        }
        log.error("요금 정정을 최종 거절했습니다. 대여 {}, 차수 {}, 사유 {}", content.rentalId(), content.revision(), reason);
        alerts.requestOpsAlert(new OpsAlert(
                OpsAlertType.BIL_CORRECTION_REJECTED,
                charge.getTenantId(),
                caseId,
                content.rentalId(),
                now,
                Map.of("rentalId", content.rentalId(), "revision", content.revision(), "rejectReason", reason.name())));
    }

    /** 금액이 줄어든 미납. 금액이 같은 정정이면 비어 있다. 0원으로 확정돼 미납이 없는 대여도 같다. */
    private Optional<Reduction> findReduction(RentalCharge charge, ChargeRevisionContent content) {
        if (content.amount() >= charge.getAmount()) {
            return Optional.empty();
        }
        return arrears.findByRentalId(content.rentalId())
                .map(found -> new Reduction(found, ChargeCorrection.create(found, content)));
    }

    /** 보관한 정정이면 그 줄을 끝내고, 바로 반영하거나 거절하는 정정이면 새로 넣는다. */
    private void save(ChargeRevision closed, OffsetDateTime now) {
        if (revisions.closeIfHeld(closed) == 0) {
            revisions.insert(closed, now);
        }
    }

    /** 2단계와 3단계. 돌려줄 차액은 여기서 기록만 하고 F-BIL-21이 payment에 요청한다. */
    private void reduce(Reduction reduction, ChargeRevisionContent content, OffsetDateTime now) {
        Arrears before = reduction.arrears();
        ChargeCorrection correction = reduction.correction();
        if (before.isPaid()) {
            requireChanged(
                    arrears.reduceIfPaid(before.getArrearsId(), correction.afterAmount(), correction.refundAmount()),
                    content);
        } else if (correction.afterAmount() > 0) {
            requireChanged(arrears.reduceIfPayable(before.getArrearsId(), correction.afterAmount()), content);
        } else {
            requireChanged(arrears.cancelIfPayable(before.getArrearsId(), now), content);
            members.addUnpaidCount(before.getUserId(), -1);
        }
        corrections.insert(correction);
        if (correction.hasRefund()) {
            diffRefunds.insert(DiffRefund.create(correction, before, now));
        }
    }

    /** 5단계. 탈퇴가 확정된 회원에게는 알리지 않는다(D-BIL-60). */
    private void alertCorrected(ChargeCorrection correction, OffsetDateTime now) {
        if (charges.isOfWithdrawnUser(correction.rentalId())) {
            return;
        }
        alerts.requestUserAlert(new UserAlert(
                UserAlertType.BIL_CHARGE_CORRECTED,
                correction.userId(),
                correction.tenantId(),
                correction.rentalId() + ":" + correction.revision(),
                correction.rentalId(),
                now,
                Map.of(
                        "rentalId", correction.rentalId(),
                        "beforeAmount", correction.beforeAmount(),
                        "afterAmount", correction.afterAmount(),
                        "refundAmount", correction.refundAmount())));
    }

    /** 회원 행을 잡고 있어 바뀌지 않을 수 없다. 일부만 바꾸면 청구액과 환불이 어긋나므로 모두 되돌린다. */
    private static void requireChanged(int changed, ChargeRevisionContent content) {
        if (changed != 1) {
            throw new IllegalStateException(
                    "요금 정정을 반영하지 못했습니다: %s 차수 %d".formatted(content.rentalId(), content.revision()));
        }
    }

    /**
     * 줄일 미납과 그 정정.
     *
     * @param arrears 줄이기 전의 미납
     */
    private record Reduction(Arrears arrears, ChargeCorrection correction) {

        /** E3. 차액 환불의 합계는 처음 낸 금액을 넘을 수 없다. */
        Optional<ChargeRejectReason> findRejectReason() {
            return correction.hasRefund() && !arrears.canRefund(correction.refundAmount())
                    ? Optional.of(ChargeRejectReason.REFUND_OVER_PAID)
                    : Optional.empty();
        }
    }
}
