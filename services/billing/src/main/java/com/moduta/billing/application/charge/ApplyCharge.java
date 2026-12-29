package com.moduta.billing.application.charge;

import com.moduta.billing.application.charge.dto.ApplyChargeCommand;
import com.moduta.billing.application.pass.PassRideRecorder;
import com.moduta.billing.application.pass.RentalPassReader;
import com.moduta.billing.application.port.AlertPort;
import com.moduta.billing.application.port.AlertPort.OpsAlert;
import com.moduta.billing.application.port.AlertPort.OpsAlertType;
import com.moduta.billing.application.port.ChargeEventPort;
import com.moduta.billing.application.port.ChargeEventPort.ProcessedCharge;
import com.moduta.billing.domain.UnprocessableEventException;
import com.moduta.billing.domain.arrears.Arrears;
import com.moduta.billing.domain.arrears.ArrearsRepository;
import com.moduta.billing.domain.charge.ChargeRevision;
import com.moduta.billing.domain.charge.ChargeRevisionId;
import com.moduta.billing.domain.charge.ChargeRevisionRepository;
import com.moduta.billing.domain.charge.ChargeRevisionResult;
import com.moduta.billing.domain.charge.RentalCharge;
import com.moduta.billing.domain.charge.RentalChargeRepository;
import com.moduta.billing.domain.member.MemberRepository;
import com.moduta.billing.domain.opscase.OpsCase;
import com.moduta.billing.domain.opscase.OpsCaseRepository;
import com.moduta.billing.domain.opscase.OpsCaseTarget;
import com.moduta.billing.domain.opscase.OpsCaseType;
import com.moduta.billing.domain.pass.PassOwner;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-BIL-17 대여 요금 확정과 미납 등록. 대여마다 처음 받은 확정을 한 번 반영하고, 다시 받으면 저장한 결과만 다시 알린다(E1).
 *
 * <p>rental은 EV-BIL-01을 받을 때까지 같은 확정을 다시 보낸다. 그래서 다시 받은 것도 결과를 답해야 회원의 새 대여가 풀린다(E2).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ApplyCharge {

    private final MemberRepository members;
    private final RentalChargeRepository charges;
    private final ChargeRevisionRepository revisions;
    private final ArrearsRepository arrears;
    private final RentalPassReader rentalPasses;
    private final PassRideRecorder rides;
    private final OpsCaseRepository opsCases;
    private final ChargeEventPort chargeEvents;
    private final AlertPort alerts;
    private final BusinessNumbers numbers;
    private final DatabaseTime databaseTime;

    /**
     * 확정 하나를 반영하거나 저장한 결과를 다시 알린다.
     *
     * @throws UnprocessableEventException 저장한 회원·지자체와 어긋나거나 아직 반영하지 못하는 정정일 때
     */
    @Transactional
    public void execute(ApplyChargeCommand command) {
        LogContext.businessId(command.getRentalId());
        // 탈퇴한 회원의 확정에는 회원 번호가 없다. 저장한 대여나 이용권에서 찾는다(D-BIL-60)
        Optional<String> chargedUserId = charges.findUserId(command.getRentalId());
        String userId = chargedUserId.orElseGet(() -> requirePassOwner(command).userId());
        if (command.getUserId() != null && !command.getUserId().equals(userId)) {
            throw new UnprocessableEventException("저장한 대여와 회원이 다릅니다: " + command.getRentalId());
        }
        members.insertIfAbsent(userId);
        members.findByIdForUpdate(userId);
        @Nullable RentalCharge charge = charges.findById(command.getRentalId()).orElse(null);
        if (charge == null) {
            applyFirst(command, requirePassOwner(command));
        } else {
            answerAgain(command, charge);
        }
    }

    private PassOwner requirePassOwner(ApplyChargeCommand command) {
        return rentalPasses.requireOwner(
                command.getTenantId(),
                List.of(command.getRentalId(), command.getRentRequestId()),
                command.getPassId(),
                command.getUserId());
    }

    /** 1~4단계. 앞 차수가 빠졌어도 그 차수의 금액이 전체라 처음 받은 것을 그대로 반영한다. */
    private void applyFirst(ApplyChargeCommand command, PassOwner owner) {
        OffsetDateTime now = databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
        ChargeRevision revision = ChargeRevision.applied(
                new ChargeRevisionId(command.getRentalId(), command.getRevision()),
                command.getTenantId(),
                command.getAmount(),
                command.getEndReason(),
                command.getCorrectionCause(),
                command.isNoCharge(),
                now);
        RentalCharge charge = RentalCharge.create(revision, owner.userId(), command.getUserId() == null, now);
        charges.insert(charge);
        revisions.insert(revision, now);
        if (charge.getAmount() > 0) {
            arrears.insert(Arrears.create(numbers.next(), charge, now));
            members.addUnpaidCount(owner.userId(), 1);
        }
        recordRide(command, owner, now);
        publish(charge, revision);
    }

    /** 2단계와 3단계. 요금 없이 끝난 대여는 사용에서 빼고, 대여 확정을 받지 못했으면 여기서 채운다. */
    private void recordRide(ApplyChargeCommand command, PassOwner owner, OffsetDateTime now) {
        PassRideRecorder.Ride ride = new PassRideRecorder.Ride(
                command.getRentRequestId(), command.getRentalId(), command.getPassId(), owner, command.getStartedAt());
        if (command.isNoCharge()) {
            rides.recordInvalid(ride, now);
        } else {
            rides.recordUsed(ride, now);
        }
    }

    /** E1. 요금, 미납, 대여 제한은 바꾸지 않는다. */
    private void answerAgain(ApplyChargeCommand command, RentalCharge charge) {
        @Nullable
        ChargeRevision received = revisions
                .findById(new ChargeRevisionId(command.getRentalId(), command.getRevision()))
                .orElse(null);
        // 지자체가 달라 거절한 차수는 그 지자체의 번호로 저장돼 있다
        String savedTenantId = received == null ? charge.getTenantId() : received.getTenantId();
        if (!savedTenantId.equals(command.getTenantId())) {
            throw new UnprocessableEventException("저장한 대여와 지자체가 다릅니다: " + command.getRentalId());
        }
        if (received == null && command.getRevision() > charge.getAppliedRevision()) {
            // 처리한 것으로 끝내면 줄어든 요금이 사라진다. F-BIL-12가 생길 때까지 실패 토픽에 남긴다
            throw new UnprocessableEventException(
                    "아직 반영하지 못하는 요금 정정입니다: %s 차수 %d".formatted(command.getRentalId(), command.getRevision()));
        }
        if (command.getUserId() == null) {
            charges.markUserWithdrawnIfNotMarked(command.getRentalId(), command.getTenantId());
        }
        if (received != null && !received.hasSameContent(command.getAmount(), command.getEndReason())) {
            openConflict(command, charge, received);
        } else if (received != null && received.getResult() == ChargeRevisionResult.REJECTED) {
            publish(charge, received);
        } else if (command.getRevision() <= charge.getAppliedRevision()) {
            publish(charge, findApplied(charge));
        }
        // 남은 것은 보관 중인 정정이다. 결제가 끝나 반영할 때 알린다
    }

    private ChargeRevision findApplied(RentalCharge charge) {
        return revisions
                .findById(new ChargeRevisionId(charge.getRentalId(), charge.getAppliedRevision()))
                .orElseThrow();
    }

    /** 어느 금액이 맞는지 정할 수 없어 저장한 것을 두고 사람이 확인한다. 반영 완료로 답하지 않는다. */
    private void openConflict(ApplyChargeCommand command, RentalCharge charge, ChargeRevision saved) {
        OffsetDateTime now = databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
        String caseId = numbers.next();
        int inserted = opsCases.insertIfAbsent(new OpsCase(
                caseId,
                OpsCaseType.CHARGE_CONFLICT,
                OpsCaseTarget.CHARGE_REVISION,
                command.getRentalId() + ":" + command.getRevision(),
                charge.getTenantId(),
                charge.getUserId(),
                Map.of(
                        "received",
                        Map.of("amount", command.getAmount(), "endReason", command.getEndReason()),
                        "saved",
                        Map.of("amount", saved.getAmount(), "endReason", saved.getEndReason())),
                now));
        if (inserted == 0) {
            return;
        }
        log.error("같은 확정 차수가 다른 내용으로 와 반영하지 않았습니다. 대여 {}, 차수 {}", command.getRentalId(), command.getRevision());
        alerts.requestOpsAlert(new OpsAlert(
                OpsAlertType.BIL_CHARGE_CONFLICT,
                charge.getTenantId(),
                caseId,
                command.getRentalId(),
                now,
                Map.of("rentalId", command.getRentalId(), "revision", command.getRevision())));
    }

    private void publish(RentalCharge charge, ChargeRevision revision) {
        chargeEvents.publishProcessed(new ProcessedCharge(
                revision.getRentalId(),
                revision.getRevision(),
                revision.getTenantId(),
                charge.getUserId(),
                revision.getResult().name(),
                revision.getRejectReason(),
                revision.getAmount(),
                Objects.requireNonNull(revision.getProcessedAt())));
    }
}
