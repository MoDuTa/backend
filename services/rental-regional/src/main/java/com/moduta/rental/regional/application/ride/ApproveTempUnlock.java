package com.moduta.rental.regional.application.ride;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.device.ApprovalEvidences;
import com.moduta.rental.regional.application.device.ApprovalEvidences.SignedResponse;
import com.moduta.rental.regional.application.permit.PermitSealer;
import com.moduta.rental.regional.application.permit.PermitSealer.Issued;
import com.moduta.rental.regional.application.permit.PermitSealer.Target;
import com.moduta.rental.regional.application.permit.UsableResponse;
import com.moduta.rental.regional.application.ride.dto.ApproveTempUnlockCommand;
import com.moduta.rental.regional.application.ride.dto.ApproveTempUnlockResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.copy.PolicyCopyRepository;
import com.moduta.rental.regional.domain.copy.PolicyVersion;
import com.moduta.rental.regional.domain.device.DeviceEventRepository;
import com.moduta.rental.regional.domain.device.DeviceResponse;
import com.moduta.rental.regional.domain.permit.PermitPurpose;
import com.moduta.rental.regional.domain.permit.PermitToken;
import com.moduta.rental.regional.domain.permit.PermitTokenRepository;
import com.moduta.rental.regional.domain.rental.FeeTerms;
import com.moduta.rental.regional.domain.rental.Rental;
import com.moduta.rental.regional.domain.rental.RentalRepository;
import com.moduta.rental.regional.domain.templock.TempUnlockRequest;
import com.moduta.rental.regional.domain.templock.TempUnlockRequestRepository;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-RNT-04 임시잠금 해제(A1-3, E1·E2·E6·E7). 예비 경로의 허가값과 새 세션 키를 준다.
 *
 * <p>대여 승인과 같이 증거 반영 → 시도 마감과 실행 기록 → 쓸 수 있는 응답인지 순서로 본다. 증거는 먼저 커밋하므로 승인을 거절해도 남는다(D-RNT-173).
 */
@Service
@RequiredArgsConstructor
public class ApproveTempUnlock {

    /** 도난 보류 중에 남은 시간이 이보다 짧으면 이만큼 준다(D-RNT-225) */
    private static final Duration MIN_HOLD_SESSION = Duration.ofHours(1);

    private final TempUnlockRequestRepository unlockRequests;
    private final RentalRepository rentals;
    private final BikeUsageRepository usages;
    private final PermitTokenRepository tokens;
    private final DeviceEventRepository deviceEvents;
    private final PolicyCopyRepository policies;
    private final ApprovalEvidences evidences;
    private final PermitSealer sealer;
    private final DatabaseTime databaseTime;
    private final TransactionTemplate transaction;

    /**
     * 임시잠금 해제를 승인한다.
     *
     * @throws BusinessException 승인하지 않을 때. 그 전에 반영한 증거는 그대로 남는다
     */
    public ApproveTempUnlockResult execute(ApproveTempUnlockCommand command) {
        OffsetDateTime receivedAt = now();
        String id = command.getUnlockRequestId();
        TempUnlockRequest request = unlockRequests
                .findMine(id, command.getUserId())
                .orElseThrow(() -> new BusinessException(RentalErrorCode.RNT_UNLOCK_REQUEST_NOT_FOUND));
        String bikeNo = rentals.find(request.rentalId()).orElseThrow().bikeNo();
        boolean isBeforeDeadline = receivedAt.isBefore(request.attemptDeadlineAt());
        @Nullable
        SignedResponse signed = evidences
                .receive(new ApprovalEvidences.Carried(
                        DeviceResponse.Purpose.TEMP_UNLOCK,
                        id,
                        bikeNo,
                        command.getDeviceResponse(),
                        command.getSealedRecords(),
                        receivedAt,
                        isBeforeDeadline))
                .orElse(null);
        if (!isBeforeDeadline || hasExecuted(id, signed)) {
            throw new BusinessException(RentalErrorCode.RNT_ATTEMPT_CLOSED);
        }
        return Objects.requireNonNull(transaction.execute(status -> issue(request, signed, receivedAt)));
    }

    /** 단말이 이 요청을 이미 실행했으면 다시 열지 않으므로 새 허가값이 쓸모없다(E7). */
    private boolean hasExecuted(String unlockRequestId, @Nullable SignedResponse signed) {
        return deviceEvents.hasExecuted(unlockRequestId)
                || (signed != null
                        && UsableResponse.isAnswerTo(
                                signed.response(),
                                PermitPurpose.TEMP_UNLOCK,
                                unlockRequestId,
                                tokens.findAll(unlockRequestId))
                        && signed.response().unlock().isExecuted());
    }

    private ApproveTempUnlockResult issue(
            TempUnlockRequest found, @Nullable SignedResponse signed, OffsetDateTime receivedAt) {
        String id = found.unlockRequestId();
        Rental rental = rentals.findForUpdate(found.rentalId()).orElseThrow();
        TempUnlockRequest request = unlockRequests.get(id);
        if (!request.isOpen()) {
            throw new BusinessException(RentalErrorCode.RNT_ATTEMPT_CLOSED);
        }
        if (rental.isEnded() || usages.get(rental.bikeNo()).status() != UsageStatus.TEMP_LOCKED) {
            throw new BusinessException(RentalErrorCode.RNT_NOT_TEMP_LOCKED);
        }
        List<PermitToken> tokensOfRequest = tokens.findAll(id);
        UsableResponse response = Optional.ofNullable(signed)
                .flatMap(value -> UsableResponse.of(value.response(), PermitPurpose.TEMP_UNLOCK, id, tokensOfRequest))
                .orElseThrow(() -> new BusinessException(RentalErrorCode.RNT_DEVICE_RESPONSE_INVALID));
        Issued issued = sealer.findIssued(
                        id,
                        response.deviceNonce(),
                        unlockRequests.findSessionKey(id).orElse(null))
                .or(() -> seal(rental, id, response, Objects.requireNonNull(signed)))
                .orElseThrow(() -> new BusinessException(RentalErrorCode.RNT_DEVICE_RESPONSE_INVALID));
        return new ApproveTempUnlockResult(
                id,
                issued.permit().value(),
                issued.sessionKey(),
                issued.deliverBy(receivedAt),
                request.attemptDeadlineAt());
    }

    private Optional<Issued> seal(
            Rental rental, String unlockRequestId, UsableResponse response, SignedResponse signed) {
        OffsetDateTime now = now();
        return sealer.seal(
                new Target(PermitPurpose.TEMP_UNLOCK, rental.bikeNo(), rental.rentalId(), unlockRequestId),
                response,
                signed.key(),
                unlockRequests.findSessionKey(unlockRequestId).orElse(null),
                sessionValidSeconds(rental, now),
                now,
                sessionKey -> unlockRequests.startPending(unlockRequestId, sessionKey));
    }

    /**
     * 도난 전환 예정 시각까지 남은 시간. 그 뒤에는 도난으로 끝난 대여라 세션 키로 열 수 없어야 한다.
     *
     * <p>도난 보류 중이면 예정 시각이 지나도 전환되지 않으므로, 다시 잠가 반납할 만큼은 준다(D-RNT-225). 고정한 요금 항목이 없으면 지금 정책의 도난 기준을 쓴다.
     */
    private long sessionValidSeconds(Rental rental, OffsetDateTime now) {
        @Nullable FeeTerms terms = rental.feeTerms();
        int theftHours = terms != null
                ? terms.theftHours()
                : policies.findCurrent(now).map(PolicyVersion::theftHours).orElse(0);
        Duration remaining = Duration.between(now, rental.dueAt().plusHours(theftHours));
        if (rental.isTheftHold() && remaining.compareTo(MIN_HOLD_SESSION) < 0) {
            remaining = MIN_HOLD_SESSION;
        }
        // 전환 작업이 아직 돌지 않아 예정 시각이 지났어도 단말은 1초 이상만 받는다
        return Math.max(1, remaining.toSeconds());
    }

    private OffsetDateTime now() {
        return databaseTime.now().atOffset(ZoneOffset.UTC);
    }
}
