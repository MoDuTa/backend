package com.moduta.rental.regional.application.rent;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.bike.BikeLocks;
import com.moduta.rental.regional.application.bike.LockedBike;
import com.moduta.rental.regional.application.copy.ApplyTenantStatus;
import com.moduta.rental.regional.application.copy.dto.SyncBlockedCopyCommand;
import com.moduta.rental.regional.application.permit.PermitWriter;
import com.moduta.rental.regional.application.port.CentralSlotPort;
import com.moduta.rental.regional.application.port.CentralSlotPort.BlockReason;
import com.moduta.rental.regional.application.port.PassPort;
import com.moduta.rental.regional.application.port.TenantPort;
import com.moduta.rental.regional.application.rent.dto.IssueRentTicketResult;
import com.moduta.rental.regional.application.rent.dto.RecoverBlockedRentCommand;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.copy.BikeCopyRepository;
import com.moduta.rental.regional.domain.copy.PolicyVersion;
import com.moduta.rental.regional.domain.permit.PermitPurpose;
import com.moduta.rental.regional.domain.permit.PermitToken;
import com.moduta.rental.regional.domain.permit.PermitTokenRepository;
import com.moduta.rental.regional.domain.permit.SignedText;
import com.moduta.rental.regional.domain.rent.PassEligibility;
import com.moduta.rental.regional.domain.rent.RentTicket;
import com.moduta.rental.regional.domain.rent.RentTicketRepository;
import com.moduta.rental.regional.domain.rent.SlotHolder;
import com.moduta.rental.regional.domain.rent.SlotState;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-RNT-01 자전거 대여(1~3단계, A5, E1~E3). 대여 자격을 순서대로 확인하고 대여 시도권과 허가 토큰을 준다.
 *
 * <p>아무것도 선점하지 않으므로 QR만 찍고 떠나도 풀 것이 없다. 유실 복구와 사본 맞추기는 응답과 따로 돈다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IssueRentTicket {

    /** 대여 시도권과 상태 확인용 토큰의 유효 시간이자 시도 마감까지의 시간 */
    static final Duration VALID = Duration.ofSeconds(60);

    private final BikeLocks bikes;
    private final BikeCopyRepository copies;
    private final RentConditions conditions;
    private final SlotGuide slotGuide;
    private final CentralSlotPort slots;
    private final PassPort passes;
    private final TenantPort tenants;
    private final ApplyTenantStatus applyTenantStatus;
    private final RentTicketRepository tickets;
    private final PermitTokenRepository tokens;
    private final PermitWriter writer;
    private final BusinessNumbers numbers;
    private final DatabaseTime databaseTime;
    private final DeploymentNames names;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transaction;

    /**
     * 사전 조회.
     *
     * @throws BusinessException 처음 걸린 자격 하나의 사유
     */
    public IssueRentTicketResult execute(String userId, String bikeNo) {
        if (!bikes.isLocal(bikeNo)) {
            throw new BusinessException(RentalErrorCode.RNT_TENANT_MISMATCH);
        }
        List<String> publicKeys = findPublicKeys(bikeNo);
        checkSlot(userId, ask(() -> slots.getSlot(userId)));

        LockedBike bike = bikes.read(bikeNo).orElseThrow();
        boolean isOnlyInUse = conditions.isOnlyInUse(bike);
        if (!isOnlyInUse) {
            conditions.findBikeBlock(bike).ifPresent(code -> {
                throw new BusinessException(code);
            });
        }
        try {
            PolicyVersion policy = checkTenantAndPolicy();
            PassEligibility.Pass pass = checkPass(userId);
            return isOnlyInUse
                    ? issueStatusCheck(bikeNo, publicKeys)
                    : issueTicket(userId, bike, policy, pass, publicKeys);
        } catch (BusinessException e) {
            // 자전거도 걸려 있으므로 처음 걸린 사유는 자전거다. 응답을 받지 못한 것은 그대로 알린다
            boolean isUnknown = e.getErrorCode() == RentalErrorCode.RNT_DEPENDENCY_UNAVAILABLE;
            throw isOnlyInUse && !isUnknown ? new BusinessException(RentalErrorCode.RNT_BIKE_NOT_AVAILABLE) : e;
        }
    }

    private List<String> findPublicKeys(String bikeNo) {
        boolean isRegistered = copies.exists(bikeNo);
        List<String> keys = isRegistered ? copies.findPublicKeys(bikeNo, now()) : List.of();
        if (keys.isEmpty()) {
            publish(SyncBlockedCopyCommand.bike(bikeNo));
            throw new BusinessException(
                    isRegistered ? RentalErrorCode.RNT_BIKE_DEVICE_NOT_LINKED : RentalErrorCode.RNT_BIKE_NOT_FOUND);
        }
        return keys;
    }

    private void checkSlot(String userId, SlotState slot) {
        if (slot.isWithdrawLocked()) {
            throw new BusinessException(RentalErrorCode.RNT_WITHDRAWAL_IN_PROGRESS);
        }
        SlotHolder occupant = slot.occupant();
        if (occupant != null) {
            SlotGuide.Guide guide = slotGuide.explain(occupant);
            if (guide.isRecoverable()) {
                publish(new RecoverBlockedRentCommand(userId, BlockReason.SLOT, occupant));
            }
            throw new BusinessException(guide.code());
        }
        SlotHolder pendingFee = slot.pendingFee();
        if (pendingFee != null) {
            publish(new RecoverBlockedRentCommand(userId, BlockReason.FEE_PENDING, pendingFee));
            throw new BusinessException(RentalErrorCode.RNT_FEE_PENDING);
        }
    }

    private PolicyVersion checkTenantAndPolicy() {
        if (!conditions.hasTenantCopy()) {
            applyTenantStatus.execute(ask(() -> tenants.getStatus(null)));
        }
        OffsetDateTime now = now();
        if (!conditions.isTenantRentable(now)) {
            throw new BusinessException(RentalErrorCode.RNT_TENANT_NOT_RENTABLE);
        }
        return conditions.findPolicy(now).orElseThrow(() -> {
            publish(SyncBlockedCopyCommand.policy());
            return new BusinessException(RentalErrorCode.RNT_POLICY_NOT_READY);
        });
    }

    private PassEligibility.Pass checkPass(String userId) {
        PassEligibility eligibility = ask(() -> passes.getEligibility(userId));
        if (eligibility.rejection() != null) {
            throw new BusinessException(RentRejections.of(eligibility.rejection()));
        }
        return Objects.requireNonNull(eligibility.pass());
    }

    private IssueRentTicketResult issueTicket(
            String userId, LockedBike bike, PolicyVersion policy, PassEligibility.Pass pass, List<String> publicKeys) {
        String requestId = numbers.next(names.tenantId().orElseThrow());
        String bikeNo = bike.usage().bikeNo();
        String stationId = Objects.requireNonNull(bike.usage().currentStationId());
        SignedText token = writer.writeToken(PermitPurpose.RENT, bikeNo, requestId, 1);
        OffsetDateTime issuedAt = Objects.requireNonNull(transaction.execute(status -> {
            OffsetDateTime now = now();
            tickets.replaceValid(new RentTicket(
                    requestId,
                    userId,
                    bikeNo,
                    stationId,
                    policy.policyVersion(),
                    pass.passId(),
                    pass.rideMinutes(),
                    now));
            saveToken(PermitPurpose.RENT, bikeNo, requestId, now);
            return now;
        }));
        return IssueRentTicketResult.builder()
                .result(IssueRentTicketResult.Type.ISSUED)
                .rentRequestId(requestId)
                .attemptDeadlineAt(issuedAt.plus(VALID))
                .permitToken(token)
                .devicePublicKeys(publicKeys)
                .passId(pass.passId())
                .rideMinutes(pass.rideMinutes())
                .returnableTenantId(tenantId())
                .build();
    }

    private IssueRentTicketResult issueStatusCheck(String bikeNo, List<String> publicKeys) {
        String requestId = numbers.next(names.tenantId().orElseThrow());
        SignedText token = writer.writeToken(PermitPurpose.STATUS_CHECK, bikeNo, requestId, 1);
        OffsetDateTime issuedAt = Objects.requireNonNull(transaction.execute(status -> {
            OffsetDateTime now = now();
            saveToken(PermitPurpose.STATUS_CHECK, bikeNo, requestId, now);
            return now;
        }));
        return IssueRentTicketResult.builder()
                .result(IssueRentTicketResult.Type.STATUS_CHECK)
                .attemptDeadlineAt(issuedAt.plus(VALID))
                .permitToken(token)
                .devicePublicKeys(publicKeys)
                .returnableTenantId(tenantId())
                .build();
    }

    private void saveToken(PermitPurpose purpose, String bikeNo, String requestId, OffsetDateTime now) {
        tokens.insertIfAbsent(new PermitToken(requestId, 1, purpose, bikeNo, writer.serverKeyId(), now, null));
    }

    /** 응답이 없거나 계약과 다른 답이면 자격을 확인하지 못한 것이므로 건너뛰지 않고 거절한다(E3). */
    private <T> T ask(Supplier<T> call) {
        try {
            return call.get();
        } catch (RemoteCallException | IllegalArgumentException e) {
            log.warn("대여 자격을 확인하지 못해 사전 조회를 거절합니다", e);
            throw new BusinessException(RentalErrorCode.RNT_DEPENDENCY_UNAVAILABLE);
        }
    }

    /** 커밋한 뒤에 도는 일을 맡긴다. 거절 응답은 기다리지 않는다. */
    private void publish(Object command) {
        transaction.executeWithoutResult(status -> events.publishEvent(command));
    }

    private OffsetDateTime now() {
        return databaseTime.now().atOffset(ZoneOffset.UTC);
    }

    private String tenantId() {
        return names.tenantId().orElseThrow().value();
    }
}
