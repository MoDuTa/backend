package com.moduta.billing.application.pass;

import com.moduta.billing.domain.UnprocessableEventException;
import com.moduta.billing.domain.opscase.OpsCase;
import com.moduta.billing.domain.opscase.OpsCaseRepository;
import com.moduta.billing.domain.opscase.OpsCaseTarget;
import com.moduta.billing.domain.opscase.OpsCaseType;
import com.moduta.billing.domain.pass.Pass;
import com.moduta.billing.domain.pass.PassOwner;
import com.moduta.billing.domain.pass.PassRepository;
import com.moduta.billing.domain.pass.PassUsage;
import com.moduta.billing.domain.pass.PassUsageRepository;
import com.moduta.billing.domain.pass.PassUsageRepositoryCustom.HeldRide;
import com.moduta.common.core.number.BusinessNumbers;
import java.time.OffsetDateTime;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 대여를 이용권의 사용 기록에 남기고 유효기간을 다시 정한다. 대여 확정(F-BIL-16), 요금 확정(F-BIL-17), 환불 결과(F-BIL-19)가 함께 쓴다.
 *
 * <p>두 이벤트는 순서 없이 오고 여러 번 온다. 확정이나 무효로 한 번 끝난 기록은 늦게 온 확정과 해제가 바꾸지 못한다. 회원 행을 잡은 뒤에 부른다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PassRideRecorder {

    private final PassRepository passes;
    private final PassUsageRepository usages;
    private final OpsCaseRepository opsCases;
    private final BusinessNumbers numbers;

    /** 이용권으로 시작한 대여 */
    public record Ride(
            String rentRequestId, String rentalId, String passId, PassOwner owner, OffsetDateTime startedAt) {}

    /** 유효 사용으로 남긴다. 환불 중이거나 환불된 이용권은 되살리지 않는다(D-BIL-18). */
    public void recordUsed(Ride ride, OffsetDateTime now) {
        if (openUsage(ride, now).isRideRecorded()) {
            return;
        }
        Pass pass = passes.findById(ride.passId()).orElseThrow();
        switch (pass.getStatus()) {
            case ISSUED, VOID -> {
                usages.useIfNotRecorded(ride.rentRequestId(), ride.rentalId(), ride.startedAt(), now);
                passes.refreshPeriod(ride.passId());
            }
            // 환불이 거절되면 recordHeldAsUsed가 유효 사용으로 되살린다
            case REFUNDING ->
                usages.keepRideIfNotRecorded(ride.rentRequestId(), ride.rentalId(), ride.startedAt(), true);
            case REFUNDED -> {
                usages.keepRideIfNotRecorded(ride.rentRequestId(), ride.rentalId(), ride.startedAt(), false);
                openRefundedRideCase(
                        new HeldRide(ride.rentRequestId(), ride.rentalId(), ride.startedAt()),
                        ride.passId(),
                        ride.owner(),
                        now);
            }
        }
    }

    /** 요금 없이 끝난 대여를 사용에서 뺀다. 남은 유효 대여가 없으면 이용권은 사용 전으로 돌아가고(D-BIL-15), 탈퇴한 회원의 것이면 소멸한다. */
    public void recordInvalid(Ride ride, OffsetDateTime now) {
        openUsage(ride, now);
        if (usages.invalidateIfValid(ride.rentRequestId(), ride.rentalId(), ride.startedAt(), now) == 1) {
            refreshPeriodAfterInvalid(ride.passId());
        }
    }

    /** 요금 정정으로 요금 없이 끝난 대여를 사용에서 뺀다. 대여는 첫 요금 확정이 이미 남겼다(F-BIL-12 2단계). */
    public void recordInvalid(String rentalId, OffsetDateTime now) {
        usages.invalidateRideIfValid(rentalId, now).ifPresent(this::refreshPeriodAfterInvalid);
    }

    /** 만료돼 탈퇴 확정 때 그대로 둔 이용권이 다시 유효해질 수 있어 소멸을 다시 본다(D-BIL-64). */
    private void refreshPeriodAfterInvalid(String passId) {
        passes.refreshPeriod(passId);
        passes.voidIfUnexpiredAtWithdrawal(passId);
    }

    /** 환불하지 못해 발급으로 돌아간 이용권에 보관한 대여를 유효 사용으로 되살린다(F-BIL-16 E2, F-BIL-19 3단계). */
    public void recordHeldAsUsed(String passId, OffsetDateTime now) {
        if (usages.useHeldRides(passId, now) > 0) {
            passes.refreshPeriod(passId);
        }
    }

    /** 환불이 끝난 이용권에 보관한 대여를 되살리지 않고 기록으로 남긴다(F-BIL-16 E2, F-BIL-19 1단계). */
    public void recordHeldAsRefunded(String passId, PassOwner owner, OffsetDateTime now) {
        usages.discardHeldRides(passId).forEach(ride -> openRefundedRideCase(ride, passId, owner, now));
    }

    /** 사용 표시가 없는 요청은 해제된 것으로 만들어 두고 이어서 바꾼다. */
    private PassUsage openUsage(Ride ride, OffsetDateTime now) {
        usages.insertReleasedIfAbsent(ride.rentRequestId(), ride.passId(), ride.owner(), now);
        PassUsage usage = usages.findById(ride.rentRequestId()).orElseThrow();
        if (!usage.getPassId().equals(ride.passId())
                || (usage.getRentalId() != null && !usage.getRentalId().equals(ride.rentalId()))) {
            throw new UnprocessableEventException("같은 대여 요청이 다른 이용권이나 대여로 왔습니다: " + ride.rentRequestId());
        }
        return usage;
    }

    private void openRefundedRideCase(HeldRide ride, String passId, PassOwner owner, OffsetDateTime now) {
        int inserted = opsCases.insertIfAbsent(new OpsCase(
                numbers.next(),
                OpsCaseType.REFUNDED_PASS_RIDE,
                OpsCaseTarget.PASS_USAGE,
                ride.rentRequestId(),
                owner.tenantId(),
                owner.userId(),
                Map.of(
                        "rentalId",
                        ride.rentalId(),
                        "passId",
                        passId,
                        "startedAt",
                        ride.startedAt().toString()),
                now));
        if (inserted == 1) {
            log.warn("환불된 이용권의 대여가 확정됐습니다. 대여 {}, 이용권 {}", ride.rentalId(), passId);
        }
    }
}
