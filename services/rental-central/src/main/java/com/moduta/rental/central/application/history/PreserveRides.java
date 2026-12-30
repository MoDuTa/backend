package com.moduta.rental.central.application.history;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.central.application.history.dto.PreserveRidesCommand;
import com.moduta.rental.central.application.history.dto.PreserveRidesResult;
import com.moduta.rental.central.domain.RentalErrorCode;
import com.moduta.rental.central.domain.handover.HandoverVerificationRepository;
import com.moduta.rental.central.domain.history.PreservedRide;
import com.moduta.rental.central.domain.history.PreservedRow;
import com.moduta.rental.central.domain.history.RideHistoryRepository;
import com.moduta.rental.central.domain.slot.UserSlotRepository;
import com.moduta.rental.central.domain.withdrawal.WithdrawalLockRepository;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-34 중앙 이용 내역 반영(철거 전 2단계, 상세 보존). 같은 번호가 다시 와도 합친다. 이벤트는 다시 보내지 않는다. */
@Service
@RequiredArgsConstructor
public class PreserveRides {

    private final HandoverVerificationRepository verifications;
    private final UserSlotRepository slots;
    private final WithdrawalLockRepository locks;
    private final RideHistoryRepository rides;
    private final DatabaseTime databaseTime;

    @Transactional
    public PreserveRidesResult execute(PreserveRidesCommand command) {
        String tenantId = command.getPrevTenantId();
        if (!command.getRides().stream().allMatch(ride -> ride.getRideId().startsWith(tenantId + "-"))) {
            throw new BusinessException(RentalErrorCode.RNT_INVALID_REQUEST);
        }
        verifications.lockTenant(tenantId);
        if (verifications.existsOtherEnd(tenantId, command.getEndAppliedNo())) {
            throw new BusinessException(RentalErrorCode.RNT_HANDOVER_NOT_READY);
        }
        if (verifications.isSwitched(tenantId)) {
            throw new BusinessException(RentalErrorCode.RNT_HANDOVER_SWITCHED);
        }

        List<PreservedRow> saved = rides.preserve(
                tenantId,
                withoutWithdrawnUsers(command.getRides()),
                databaseTime.now().atOffset(ZoneOffset.UTC));
        int createdCount = (int) saved.stream().filter(PreservedRow::isCreated).count();
        return new PreserveRidesResult(
                saved.size(),
                createdCount,
                saved.size() - createdCount,
                saved.stream()
                        .filter(PreservedRow::isUnlinked)
                        .map(PreservedRow::rideId)
                        .toList());
    }

    /** 탈퇴가 확정된 회원의 번호를 뺀다(D-RNT-202). */
    private List<PreservedRide> withoutWithdrawnUsers(List<PreservedRide> received) {
        List<String> userIds = received.stream()
                .flatMap(ride -> Stream.ofNullable(ride.getUserId()))
                .distinct()
                .toList();
        // 탈퇴 확정과 차례를 세운다. 잠근 다음 문장에서 읽어야 기다리는 동안 커밋된 탈퇴 확정이 보인다
        slots.lockKeys(userIds);
        Set<String> withdrawn = locks.findConfirmed(userIds);
        return received.stream()
                .map(ride -> {
                    String userId = ride.getUserId();
                    return userId != null && withdrawn.contains(userId) ? ride.withoutUser() : ride;
                })
                .toList();
    }
}
