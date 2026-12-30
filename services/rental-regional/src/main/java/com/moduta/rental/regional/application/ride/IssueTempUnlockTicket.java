package com.moduta.rental.regional.application.ride;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.permit.PermitWriter;
import com.moduta.rental.regional.application.ride.dto.IssueTempUnlockTicketResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.copy.BikeCopyRepository;
import com.moduta.rental.regional.domain.permit.PermitPurpose;
import com.moduta.rental.regional.domain.permit.PermitToken;
import com.moduta.rental.regional.domain.permit.PermitTokenRepository;
import com.moduta.rental.regional.domain.rental.Rental;
import com.moduta.rental.regional.domain.rental.RentalRepository;
import com.moduta.rental.regional.domain.templock.TempUnlockReason;
import com.moduta.rental.regional.domain.templock.TempUnlockRequestRepository;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-04 임시잠금 해제(A1-1, E1·E8). 세션 키로 풀 수 없을 때 쓰는 예비 경로의 시도권과 허가 토큰을 준다. */
@Service
@RequiredArgsConstructor
public class IssueTempUnlockTicket {

    /** 시도권의 유효 시간이자 시도 마감까지의 시간 */
    private static final Duration VALID = Duration.ofSeconds(60);

    private final RentalRepository rentals;
    private final BikeUsageRepository usages;
    private final BikeCopyRepository copies;
    private final TempUnlockRequestRepository unlockRequests;
    private final PermitTokenRepository tokens;
    private final TempUnlockSession sessions;
    private final PermitWriter writer;
    private final BusinessNumbers numbers;
    private final DatabaseTime databaseTime;
    private final DeploymentNames names;

    /**
     * 시도권을 발급한다. 같은 대여의 앞 시도권은 무효가 된다.
     *
     * @throws BusinessException 본인의 대여가 아니거나, 끝났거나, 서버 기준 임시잠금이 아니거나, 도난 전환 예정 시각이 됐을 때
     */
    @Transactional
    public IssueTempUnlockTicketResult execute(String userId, String rentalId, TempUnlockReason reason) {
        Rental rental = rentals.findForUpdate(rentalId)
                .filter(found -> userId.equals(found.userId()))
                .orElseThrow(() -> new BusinessException(RentalErrorCode.RNT_RENTAL_NOT_FOUND));
        if (rental.isEnded()) {
            throw new BusinessException(RentalErrorCode.RNT_RENTAL_ENDED);
        }
        String bikeNo = rental.bikeNo();
        if (usages.get(bikeNo).status() != UsageStatus.TEMP_LOCKED) {
            throw new BusinessException(RentalErrorCode.RNT_NOT_TEMP_LOCKED);
        }
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        // 승인에서 거절될 시도권을 주지 않는다
        sessions.validFor(rental, now);
        OffsetDateTime deadline = now.plus(VALID);
        String unlockRequestId = numbers.next(names.tenantId().orElseThrow());
        unlockRequests.replaceOpen(unlockRequestId, rentalId, reason, now, deadline);
        tokens.insertIfAbsent(new PermitToken(
                unlockRequestId, 1, PermitPurpose.TEMP_UNLOCK, bikeNo, writer.serverKeyId(), now, null));
        return new IssueTempUnlockTicketResult(
                unlockRequestId,
                writer.writeToken(PermitPurpose.TEMP_UNLOCK, bikeNo, unlockRequestId, 1),
                copies.findPublicKeys(bikeNo, now),
                deadline);
    }
}
