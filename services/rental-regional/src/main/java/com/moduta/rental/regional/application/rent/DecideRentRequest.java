package com.moduta.rental.regional.application.rent;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.port.CentralSlotPort;
import com.moduta.rental.regional.application.port.RentEventPort.ReleaseReason;
import com.moduta.rental.regional.application.rent.dto.DecideRentRequestCommand;
import com.moduta.rental.regional.application.rent.dto.DecideRentRequestCommand.Decision;
import com.moduta.rental.regional.application.rent.dto.DecideRentRequestResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.anomaly.Anomaly;
import com.moduta.rental.regional.domain.anomaly.AnomalyRepository;
import com.moduta.rental.regional.domain.anomaly.AnomalyType;
import com.moduta.rental.regional.domain.rent.AdminDecision;
import com.moduta.rental.regional.domain.rent.DecisionBasis;
import com.moduta.rental.regional.domain.rent.FailReason;
import com.moduta.rental.regional.domain.rent.RentRequest;
import com.moduta.rental.regional.domain.rent.RentRequestRepository;
import com.moduta.rental.regional.domain.rent.RentRequestStatus;
import com.moduta.rental.regional.domain.rent.SlotAnswer;
import com.moduta.rental.regional.domain.rent.SlotRejection;
import com.moduta.rental.regional.domain.rental.RentalPeriod;
import com.moduta.rental.regional.domain.rental.StartedRental;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-RNT-08 결과 확인 중 대여 요청 처리. 관리자에게 이관된 해제 대기 대여 요청을 현장 확인 결과로 확정하거나 실패로 정한다.
 *
 * <p>신고로 자리를 비운 요청을 확정할 때만 중앙 rental에 자리를 다시 잡는다. 부르기 전에 자리 차수를 올려 커밋하고, 답을 받은 뒤 대여 요청이 그대로일 때만
 * 확정한다(D-RNT-211).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DecideRentRequest {

    /** 답을 기다리는 사이 자리 차수가 바뀌면 처음부터 한 번만 다시 처리한다(E5). */
    private static final int MAX_ATTEMPTS = 2;

    private final RentRequestRepository requests;
    private final AnomalyRepository anomalies;
    private final RentConditions conditions;
    private final RentOutcomes outcomes;
    private final LateConfirmNotice lateConfirmNotice;
    private final CentralSlotPort slots;
    private final DatabaseTime databaseTime;
    private final TransactionTemplate transaction;

    /**
     * 관리자 처리.
     *
     * @throws BusinessException 처리하지 않을 때. 대여 요청은 해제 대기 그대로다
     */
    public DecideRentRequestResult execute(DecideRentRequestCommand command) {
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            Step begun = run(() -> begin(command));
            SlotAsk ask = begun.ask();
            Step last = ask == null ? begun : settle(command, ask);
            RentalErrorCode code = last.rejection();
            if (code != null) {
                throw new BusinessException(code);
            }
            if (last.result() != null) {
                return last.result();
            }
        }
        // 나중에 바꾼 쪽이 더 뒤 차수로 자리를 마무리하므로 해제를 보내지 않는다
        throw new BusinessException(RentalErrorCode.RNT_DEPENDENCY_UNAVAILABLE);
    }

    /**
     * 트랜잭션 하나의 결과. 셋 다 null이면 대여 요청이 그사이 바뀌어 처음부터 다시 처리한다.
     *
     * @param rejection 커밋한 뒤에 답할 거절. 자리 해제를 남긴 거절은 되돌리지 않아야 해서 예외로 던지지 않는다
     */
    private record Step(
            @Nullable DecideRentRequestResult result,
            @Nullable SlotAsk ask,
            @Nullable RentalErrorCode rejection) {
        static final Step CHANGED = new Step(null, null, null);
    }

    /**
     * 중앙 rental에 물을 자리.
     *
     * @param slotSeq 이 물음에 쓴 자리 차수
     */
    private record SlotAsk(String userId, int slotSeq) {}

    private Step begin(DecideRentRequestCommand command) {
        if (conditions.isTenantEnded(now()) != command.isCentralMaster()) {
            throw new BusinessException(RentalErrorCode.RNT_ACCESS_DENIED);
        }
        RentRequest request = lockUndecided(command);
        if (command.getDecision() == Decision.FAIL) {
            return fail(command, request);
        }
        String userId = requireConfirmable(request);
        if (!request.isReleasedByReport()) {
            return confirm(command, request, userId);
        }
        return new Step(null, new SlotAsk(userId, requests.raiseSlotSeq(request.rentRequestId())), null);
    }

    private Step settle(DecideRentRequestCommand command, SlotAsk ask) {
        SlotAnswer answer = reoccupy(command.getRentRequestId(), ask);
        return run(() -> {
            RentRequest request = lockUndecided(command);
            requireNoAnomaly(request);
            if (request.slotSeq() != ask.slotSeq()) {
                return Step.CHANGED;
            }
            if (answer != null && answer.isTaken()) {
                return confirm(command, request, requireUser(request));
            }
            // 중앙이 자리를 잡고 응답만 유실됐거나 앞선 요청이 늦게 처리될 수 있어 해제를 보낸다
            outcomes.releaseSlot(request, ReleaseReason.REPORT_RELEASED, now());
            boolean isUnknown = answer == null || answer.rejection() == SlotRejection.ALREADY_RELEASED;
            return new Step(
                    null,
                    null,
                    isUnknown
                            ? RentalErrorCode.RNT_DEPENDENCY_UNAVAILABLE
                            : RentalErrorCode.RNT_SLOT_OCCUPIED_BY_OTHER);
        });
    }

    private @Nullable SlotAnswer reoccupy(String rentRequestId, SlotAsk ask) {
        try {
            return slots.reoccupy(ask.userId(), rentRequestId, ask.slotSeq());
        } catch (RemoteCallException | IllegalArgumentException e) {
            log.warn("이용자 자리를 다시 잡지 못해 대여로 확정하지 않습니다: {}", rentRequestId, e);
            return null;
        }
    }

    /** 이관된 해제 대기 대여 요청을 잠근다. 그 사이 결과가 정해졌으면 거절한다(E1). */
    private RentRequest lockUndecided(DecideRentRequestCommand command) {
        RentRequest request = requests.findForUpdate(command.getRentRequestId())
                .orElseThrow(() -> new BusinessException(RentalErrorCode.RNT_RENT_REQUEST_NOT_FOUND));
        if (!request.isPending()) {
            throw new BusinessException(RentalErrorCode.RNT_REQUEST_ALREADY_DECIDED);
        }
        if (request.escalatedAt() == null) {
            throw new BusinessException(RentalErrorCode.RNT_RENT_REQUEST_NOT_FOUND);
        }
        return request;
    }

    /** 이상 건만 남긴 요청(E3)을 탈퇴한 이용자의 요청(E2)보다 먼저 거절한다. */
    private String requireConfirmable(RentRequest request) {
        requireNoAnomaly(request);
        return requireUser(request);
    }

    private void requireNoAnomaly(RentRequest request) {
        if (anomalies.exists(Anomaly.requestKey(AnomalyType.OPEN_AFTER_FAIL, request.rentRequestId()))) {
            throw new BusinessException(RentalErrorCode.RNT_REQUEST_NOT_CONFIRMABLE);
        }
    }

    private static String requireUser(RentRequest request) {
        String userId = request.userId();
        if (userId == null) {
            throw new BusinessException(RentalErrorCode.RNT_SLOT_OCCUPIED_BY_OTHER);
        }
        return userId;
    }

    private Step confirm(DecideRentRequestCommand command, RentRequest request, String userId) {
        OffsetDateTime now = now();
        StartedRental rental = outcomes.confirm(
                request,
                userId,
                Objects.requireNonNull(request.lastPermitAt()),
                DecisionBasis.ADMIN,
                new AdminDecision(command.getAdminId(), command.getMemo()),
                now);
        lateConfirmNotice.request(rental, userId, now);
        return decided(
                command,
                RentRequestStatus.CONFIRMED,
                new RentalPeriod(rental.rentalId(), rental.startedAt(), rental.dueAt()),
                now);
    }

    private Step fail(DecideRentRequestCommand command, RentRequest request) {
        OffsetDateTime now = now();
        outcomes.fail(
                request,
                DecisionBasis.ADMIN,
                FailReason.ADMIN_FAILED,
                new AdminDecision(command.getAdminId(), command.getMemo()),
                now);
        return decided(command, RentRequestStatus.FAILED, null, now);
    }

    private static Step decided(
            DecideRentRequestCommand command,
            RentRequestStatus status,
            @Nullable RentalPeriod rental,
            OffsetDateTime now) {
        return new Step(
                new DecideRentRequestResult(command.getRentRequestId(), status, rental, command.getAdminId(), now),
                null,
                null);
    }

    private Step run(Supplier<Step> body) {
        return Objects.requireNonNull(transaction.execute(status -> body.get()));
    }

    private OffsetDateTime now() {
        return databaseTime.now().atOffset(ZoneOffset.UTC);
    }
}
