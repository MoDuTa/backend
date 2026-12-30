package com.moduta.rental.regional.application.rent;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.port.CentralSlotPort;
import com.moduta.rental.regional.application.port.FeeEventPort;
import com.moduta.rental.regional.application.port.RentEventPort;
import com.moduta.rental.regional.application.port.RentEventPort.ReleaseReason;
import com.moduta.rental.regional.application.rent.dto.RecoverBlockedRentCommand;
import com.moduta.rental.regional.domain.rent.RentRequest;
import com.moduta.rental.regional.domain.rent.RentRequestRepository;
import com.moduta.rental.regional.domain.rental.RentalFeeRepository;
import com.moduta.rental.regional.domain.rental.RentalRepository;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-RNT-01 자전거 대여(E1). 막힌 이용자가 다시 시도할 때, 유실됐을 수 있는 자리 해제와 요금 확정을 다시 보낸다(D-RNT-132·134).
 *
 * <p>거절 응답을 보낸 뒤에 따로 부른다. 이번 거절은 바꾸지 않고 다음 시도에서 다시 판정한다.
 */
@Service
@RequiredArgsConstructor
public class RecoverBlockedRent {

    /** 끝난 직후에는 아직 오는 중일 수 있어 기다리고, 같은 대여는 이 간격으로 한 번만 보낸다. */
    private static final Duration INTERVAL = Duration.ofMinutes(1);

    private final CentralSlotPort slots;
    private final RentRequestRepository requests;
    private final RentalRepository rentals;
    private final RentalFeeRepository fees;
    private final RentOutcomes outcomes;
    private final RentEventPort rentEvents;
    private final FeeEventPort feeEvents;
    private final DatabaseTime databaseTime;
    private final DeploymentNames names;
    private final TransactionTemplate transaction;

    /** 다른 지역의 건이면 중앙 rental에 맡긴다. 지역끼리는 직접 부르지 않는다. */
    public void execute(RecoverBlockedRentCommand command) {
        if (!command.blocker().tenantId().equals(names.tenantId().orElseThrow().value())) {
            slots.requestRecovery(command.userId(), command.reason(), command.blocker());
            return;
        }
        String number = command.blocker().number();
        transaction.executeWithoutResult(status -> {
            switch (command.reason()) {
                case SLOT -> requests.findForUpdate(number).ifPresent(this::resendRelease);
                case FEE_PENDING -> resendFee(number);
            }
        });
    }

    private void resendRelease(RentRequest request) {
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        OffsetDateTime before = now.minus(INTERVAL);
        String id = request.rentRequestId();
        switch (request.status()) {
            // 신고로 비운 자리는 끝난 시각이 없어 바로 다시 보낸다
            case PENDING_UNLOCK -> {
                if (request.isReleasedByReport() && requests.markReleaseResentIfDue(id, now, before) == 1) {
                    outcomes.releaseSlot(request, ReleaseReason.REPORT_RELEASED, now);
                }
            }
            case FAILED -> {
                OffsetDateTime decidedAt = request.decidedAt();
                if (decidedAt != null
                        && !decidedAt.isAfter(before)
                        && requests.markReleaseResentIfDue(id, now, before) == 1) {
                    outcomes.releaseSlot(request, ReleaseReason.REQUEST_FAILED, now);
                }
            }
            case CONFIRMED -> resendRentalEnd(request, now, before);
        }
    }

    private void resendRentalEnd(RentRequest request, OffsetDateTime now, OffsetDateTime before) {
        String userId = request.userId();
        rentals.findEnd(request.rentRequestId())
                .filter(end -> userId != null && !end.endedAt().isAfter(before))
                .filter(end -> requests.markReleaseResentIfDue(end.rentalId(), now, before) == 1)
                .ifPresent(end ->
                        rentEvents.publishRentalEnded(Objects.requireNonNull(userId), end, request.slotSeq(), now));
    }

    private void resendFee(String rentalId) {
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        OffsetDateTime before = now.minus(INTERVAL);
        fees.findResendable(rentalId)
                .filter(fee -> !fee.confirmedAt().isAfter(before))
                .filter(fee -> fees.markResentIfDue(rentalId, now, before) == 1)
                .ifPresent(feeEvents::publishConfirmed);
    }
}
