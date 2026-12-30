package com.moduta.rental.regional.application.rent;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.bike.BikeLocks;
import com.moduta.rental.regional.application.device.ApprovalEvidences;
import com.moduta.rental.regional.application.device.ApprovalEvidences.SignedResponse;
import com.moduta.rental.regional.application.port.CentralSlotPort;
import com.moduta.rental.regional.application.port.PassPort;
import com.moduta.rental.regional.application.rent.PermitIssuer.Issued;
import com.moduta.rental.regional.application.rent.dto.ApproveRentCommand;
import com.moduta.rental.regional.application.rent.dto.ApproveRentResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.device.DeviceKey;
import com.moduta.rental.regional.domain.permit.PermitToken;
import com.moduta.rental.regional.domain.permit.PermitTokenRepository;
import com.moduta.rental.regional.domain.rent.DecisionBasis;
import com.moduta.rental.regional.domain.rent.FailReason;
import com.moduta.rental.regional.domain.rent.PassRejection;
import com.moduta.rental.regional.domain.rent.RentRequest;
import com.moduta.rental.regional.domain.rent.RentRequestRepository;
import com.moduta.rental.regional.domain.rent.RentRequestStatus;
import com.moduta.rental.regional.domain.rent.RentTicket;
import com.moduta.rental.regional.domain.rent.RentTicketRepository;
import com.moduta.rental.regional.domain.rent.SlotAnswer;
import com.moduta.rental.regional.domain.rent.SlotHolder;
import com.moduta.rental.regional.domain.rent.SlotRejection;
import com.moduta.rental.regional.domain.rental.RentalRepository;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-RNT-01 자전거 대여(5~7단계, A1-3, A2, E5~E12). 단말 응답을 확인하고 자전거, 이용자 자리, 이용권을 차례로 잡은 뒤 허가값을 준다.
 *
 * <p>증거 반영 → 이미 확정됐는지 → 시도 마감 → 쓸 수 있는 응답인지 순서로 본다(D-RNT-173). 다른 서비스는 대여 요청을 저장하고 커밋한 뒤에 부르므로, 부르다
 * 멈춰도 같은 번호로 다시 승인하면 이어진다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ApproveRent {

    /** 단말 난수를 받은 뒤 허가값을 전달해야 하는 시간 */
    private static final Duration DELIVERY_LIMIT = Duration.ofSeconds(8);

    private final BikeLocks bikes;
    private final RentRequestRepository requests;
    private final RentTicketRepository tickets;
    private final PermitTokenRepository tokens;
    private final RentalRepository rentals;
    private final ApprovalEvidences evidences;
    private final RentReservation reservation;
    private final CentralSlotPort slots;
    private final PassPort passes;
    private final SlotGuide slotGuide;
    private final PermitIssuer permits;
    private final RentOutcomes outcomes;
    private final DatabaseTime databaseTime;
    private final TransactionTemplate transaction;

    /**
     * 대여 승인.
     *
     * @throws BusinessException 승인하지 않을 때. 그 전에 반영한 증거와 실패 확정은 그대로 남는다
     */
    public ApproveRentResult execute(ApproveRentCommand command) {
        OffsetDateTime receivedAt = now();
        String id = command.getRentRequestId();
        if (!bikes.isLocal(id)) {
            throw new BusinessException(RentalErrorCode.RNT_TENANT_MISMATCH);
        }
        Optional<RentRequest> approved = findOwn(id, command.getUserId());
        RentTicket ticket = tickets.find(id)
                .filter(found -> approved.isPresent() || found.userId().equals(command.getUserId()))
                .orElseThrow(() -> new BusinessException(RentalErrorCode.RNT_RENT_REQUEST_NOT_FOUND));
        OffsetDateTime deadline = ticket.issuedAt().plus(IssueRentTicket.VALID);
        @Nullable
        SignedResponse signed = evidences
                .receive(new ApprovalEvidences.Carried(
                        id,
                        ticket.bikeNo(),
                        command.getDeviceResponse(),
                        command.getSealedRecords(),
                        receivedAt,
                        receivedAt.isBefore(deadline)))
                .orElse(null);
        Attempt attempt = new Attempt(id, command.getUserId(), signed, tokens.findAll(id), receivedAt);
        if (approved.isEmpty() && approveFirst(ticket, attempt)) {
            return complete(attempt, false);
        }
        return approveAgain(attempt);
    }

    /**
     * 승인 요청 하나.
     *
     * @param signed 서명을 확인한 단말 응답. 서명이 틀리거나 계약과 다르면 null
     * @param issued 이 요청으로 발급한 토큰
     */
    private record Attempt(
            String rentRequestId,
            String userId,
            @Nullable SignedResponse signed,
            List<PermitToken> issued,
            OffsetDateTime receivedAt) {

        UsableResponse usable() {
            return Optional.ofNullable(signed)
                    .flatMap(found -> UsableResponse.of(found.response(), rentRequestId, issued))
                    .orElseThrow(() -> new BusinessException(RentalErrorCode.RNT_DEVICE_RESPONSE_INVALID));
        }

        DeviceKey signer() {
            return Objects.requireNonNull(signed).key();
        }
    }

    /**
     * 첫 승인을 확인하고 자전거를 선점한다.
     *
     * @return 거짓이면 같은 시도권의 다른 승인이 먼저 대여 요청을 만들었다
     */
    private boolean approveFirst(RentTicket ticket, Attempt attempt) {
        String id = attempt.rentRequestId();
        OffsetDateTime issuedAfter = attempt.receivedAt().minus(IssueRentTicket.VALID);
        if (!tickets.isUsable(id, issuedAfter)) {
            return failUnlessApproved(attempt);
        }
        attempt.usable();
        SignedResponse signed = Objects.requireNonNull(attempt.signed());
        if (signed.response().isOpen() && reservation.isUnused(ticket.bikeNo())) {
            transaction.executeWithoutResult(
                    status -> reservation.leaveUnauthorizedOpen(ticket.bikeNo(), signed.key(), attempt.receivedAt()));
            throw new BusinessException(RentalErrorCode.RNT_UNAUTHORIZED_OPEN);
        }
        boolean isReserved = Boolean.TRUE.equals(
                transaction.execute(status -> reservation.reserve(ticket, signed.key(), attempt.receivedAt())));
        return isReserved || failUnlessApproved(attempt);
    }

    private boolean failUnlessApproved(Attempt attempt) {
        if (findOwn(attempt.rentRequestId(), attempt.userId()).isEmpty()) {
            throw new BusinessException(RentalErrorCode.RNT_TICKET_EXPIRED);
        }
        return false;
    }

    private ApproveRentResult approveAgain(Attempt attempt) {
        RentRequest request = requests.find(attempt.rentRequestId()).orElseThrow();
        if (request.status() == RentRequestStatus.CONFIRMED) {
            return confirmed(request);
        }
        if (!request.canRetry(attempt.receivedAt()) || hasExecuted(attempt)) {
            throw new BusinessException(RentalErrorCode.RNT_ATTEMPT_CLOSED);
        }
        UsableResponse response = attempt.usable();
        Optional<Issued> issued = permits.findIssued(request, response.deviceNonce());
        return issued.isPresent() ? permitted(request, issued.get(), attempt) : complete(attempt, true);
    }

    /** 단말이 이 요청을 이미 실행했으면 다시 열지 않으므로 새 허가값이 쓸모없다(E10). */
    private static boolean hasExecuted(Attempt attempt) {
        return attempt.signed() != null
                && UsableResponse.isAnswerTo(attempt.signed().response(), attempt.rentRequestId(), attempt.issued())
                && attempt.signed().response().unlock().isExecuted();
    }

    /**
     * 이용자 자리와 이용권을 잡고 허가값을 준다(6·7단계). 이미 남은 결과는 건너뛴다.
     *
     * @param isRetry 앞선 승인이 끝나기 전에 멈췄을 수 있어 billing의 결과부터 확인할지(D-RNT-03)
     */
    private ApproveRentResult complete(Attempt attempt, boolean isRetry) {
        RentRequest request = requests.find(attempt.rentRequestId()).orElseThrow();
        if (request.isSlotTaken() == null) {
            Optional<Rejection> rejected = takeSlot(attempt);
            if (rejected.isPresent()) {
                return fail(attempt, rejected.get());
            }
        }
        if (request.isPassMarked() == null) {
            Optional<Rejection> rejected = markPass(request, attempt, isRetry);
            if (rejected.isPresent()) {
                return fail(attempt, rejected.get());
            }
        }
        return issuePermit(attempt);
    }

    /** 자리나 이용권을 잡지 못한 까닭 */
    private record Rejection(FailReason reason, RentalErrorCode code) {
        static final Rejection NO_RESPONSE =
                new Rejection(FailReason.CALL_TIMEOUT, RentalErrorCode.RNT_DEPENDENCY_UNAVAILABLE);
    }

    private Optional<Rejection> takeSlot(Attempt attempt) {
        SlotAnswer answer;
        try {
            answer = slots.occupy(attempt.userId(), attempt.rentRequestId());
        } catch (RemoteCallException | IllegalArgumentException e) {
            log.warn("이용자 자리를 잡지 못해 대여 승인을 거절합니다: {}", attempt.rentRequestId(), e);
            return Optional.of(Rejection.NO_RESPONSE);
        }
        SlotRejection rejection = answer.rejection();
        if (rejection == null) {
            transaction.executeWithoutResult(status -> requests.markSlotTakenIfPending(attempt.rentRequestId()));
            return Optional.empty();
        }
        return Optional.of(new Rejection(FailReason.SLOT_REJECTED, codeOf(rejection, answer.occupant())));
    }

    private RentalErrorCode codeOf(SlotRejection rejection, @Nullable SlotHolder occupant) {
        return switch (rejection) {
            case SLOT_OCCUPIED ->
                occupant == null
                        ? RentalErrorCode.RNT_SLOT_REQUEST_IN_PROGRESS
                        : slotGuide.explain(occupant).code();
            case WITHDRAW_LOCKED -> RentalErrorCode.RNT_WITHDRAWAL_IN_PROGRESS;
            case FEE_PENDING -> RentalErrorCode.RNT_FEE_PENDING;
            case ALREADY_RELEASED -> RentalErrorCode.RNT_ATTEMPT_CLOSED;
        };
    }

    private Optional<Rejection> markPass(RentRequest request, Attempt attempt, boolean isRetry) {
        String id = attempt.rentRequestId();
        Optional<PassRejection> rejection;
        try {
            Optional<Boolean> marked = isRetry ? passes.findMarked(id) : Optional.empty();
            if (marked.isPresent()) {
                rejection = marked.get() ? Optional.empty() : Optional.of(PassRejection.USAGE_CLOSED);
            } else {
                rejection = passes.mark(request, attempt.userId());
            }
        } catch (RemoteCallException | IllegalArgumentException e) {
            log.warn("이용권 사용을 표시하지 못해 대여 승인을 거절합니다: {}", id, e);
            return Optional.of(Rejection.NO_RESPONSE);
        }
        if (rejection.isEmpty()) {
            transaction.executeWithoutResult(status -> requests.markPassMarkedIfPending(id));
        }
        return rejection.map(found -> new Rejection(FailReason.PASS_REJECTED, RentRejections.of(found)));
    }

    /**
     * 실패로 정하고 거절한다(E8). 응답이 없었어도 상대는 처리했을 수 있어 자리와 이용권을 모두 놓아준다.
     *
     * <p>같은 요청의 다른 승인이 그사이 허가값을 줬으면 단말이 열 수 있으므로 실패로 정하지 않고 허가값을 이어서 준다.
     */
    private ApproveRentResult fail(Attempt attempt, Rejection rejection) {
        boolean isPermitted = Boolean.TRUE.equals(transaction.execute(status -> {
            RentRequest request =
                    requests.findForUpdate(attempt.rentRequestId()).orElseThrow();
            if (request.isPending() && request.lastPermitAt() == null) {
                outcomes.fail(request, DecisionBasis.PRECHECK, rejection.reason(), null, now());
                return false;
            }
            return request.status() != RentRequestStatus.FAILED;
        }));
        if (isPermitted) {
            return issuePermit(attempt);
        }
        throw new BusinessException(rejection.code());
    }

    /** 다른 서비스를 부르는 사이 결과가 정해졌을 수 있어 잠그고 다시 본 뒤에 발급한다(D-RNT-111). */
    private ApproveRentResult issuePermit(Attempt attempt) {
        UsableResponse response = attempt.usable();
        return Objects.requireNonNull(transaction.execute(status -> {
            RentRequest request =
                    requests.findForUpdate(attempt.rentRequestId()).orElseThrow();
            if (request.status() == RentRequestStatus.CONFIRMED) {
                return confirmed(request);
            }
            if (!request.isPending()
                    || request.isReleasedByReport()
                    || request.isSlotTaken() == null
                    || request.isPassMarked() == null) {
                throw new BusinessException(RentalErrorCode.RNT_ATTEMPT_CLOSED);
            }
            Issued issued = permits.findIssued(request, response.deviceNonce())
                    .or(() -> permits.issue(request, response, attempt.signer(), now()))
                    .orElseThrow(() -> new BusinessException(RentalErrorCode.RNT_DEVICE_RESPONSE_INVALID));
            return permitted(request, issued, attempt);
        }));
    }

    private ApproveRentResult confirmed(RentRequest request) {
        return base(request)
                .result(ApproveRentResult.Type.CONFIRMED)
                .rental(rentals.findPeriod(request.rentRequestId()).orElseThrow())
                .build();
    }

    private static ApproveRentResult permitted(RentRequest request, Issued issued, Attempt attempt) {
        OffsetDateTime issuedAt = issued.permit().issuedAt();
        // 같은 난수로 다시 온 요청이면 단말이 난수를 낸 지 이미 지났으므로 늦출 수 없다
        OffsetDateTime countedFrom = attempt.receivedAt().isBefore(issuedAt) ? attempt.receivedAt() : issuedAt;
        return base(request)
                .result(ApproveRentResult.Type.PERMIT_ISSUED)
                .permit(issued.permit().value())
                .sessionKey(issued.sessionKey())
                .permitIssuedAt(issuedAt)
                .deliverBy(countedFrom.plus(DELIVERY_LIMIT))
                .build();
    }

    private static ApproveRentResult.ApproveRentResultBuilder base(RentRequest request) {
        return ApproveRentResult.builder()
                .rentRequestId(request.rentRequestId())
                .attemptDeadlineAt(request.deadline())
                .passId(request.passId())
                .rideMinutes(request.rideMinutes());
    }

    private Optional<RentRequest> findOwn(String rentRequestId, String userId) {
        return requests.find(rentRequestId).filter(request -> request.isOwnedBy(userId));
    }

    private OffsetDateTime now() {
        return databaseTime.now().atOffset(ZoneOffset.UTC);
    }
}
