package com.moduta.rental.regional.application.rent;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.bike.BikeLocks;
import com.moduta.rental.regional.application.bike.LockedBike;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.anomaly.Anomaly;
import com.moduta.rental.regional.domain.anomaly.AnomalyRepository;
import com.moduta.rental.regional.domain.anomaly.AnomalyType;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.device.DeviceKey;
import com.moduta.rental.regional.domain.rent.RentRequestRepository;
import com.moduta.rental.regional.domain.rent.RentTicket;
import com.moduta.rental.regional.domain.rent.RentTicketRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 첫 승인에서 대여 자격 3·4·5번을 다시 보고 자전거를 선점한다(F-RNT-01 5단계, R-RNT-02). */
@Component
@RequiredArgsConstructor
class RentReservation {

    private static final Set<UsageStatus> IN_USE =
            Set.of(UsageStatus.RENT_PENDING, UsageStatus.RIDING, UsageStatus.TEMP_LOCKED);

    private final RentTicketRepository tickets;
    private final RentRequestRepository requests;
    private final BikeUsageRepository usages;
    private final BikeLocks bikes;
    private final RentConditions conditions;
    private final AnomalyRepository anomalies;
    private final DatabaseTime databaseTime;

    /**
     * 대여 요청을 저장하고 자전거를 대여 처리 중으로 바꾼다. 거절하면 예외를 던져 모두 되돌린다.
     *
     * @param receivedAt 승인 요청을 받은 시각. 시도 마감은 이 시각으로 본다
     * @return 거짓이면 시도권이 만료했거나 무효이거나 이미 썼다
     */
    boolean reserve(RentTicket ticket, DeviceKey signer, OffsetDateTime receivedAt) {
        if (tickets.useIfValid(ticket.rentRequestId(), receivedAt.minus(IssueRentTicket.VALID)) == 0) {
            return false;
        }
        LockedBike bike = bikes.lock(ticket.bikeNo()).orElseThrow();
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        if (IN_USE.contains(bike.usage().status())) {
            throw new BusinessException(RentalErrorCode.RNT_BIKE_TAKEN);
        }
        if (!bike.isRentable()) {
            throw new BusinessException(RentalErrorCode.RNT_BIKE_NOT_AVAILABLE);
        }
        if (!conditions.isTenantRentable(now)) {
            throw new BusinessException(RentalErrorCode.RNT_TENANT_NOT_RENTABLE);
        }
        String policyVersion = conditions
                .findPolicy(now)
                .orElseThrow(() -> new BusinessException(RentalErrorCode.RNT_POLICY_NOT_READY))
                .policyVersion();
        if (!policyVersion.equals(ticket.policyVersion())) {
            throw new BusinessException(RentalErrorCode.RNT_TICKET_EXPIRED);
        }
        String stationId = Objects.requireNonNull(bike.usage().currentStationId());
        requests.insert(ticket, signer, stationId, now, ticket.issuedAt().plus(IssueRentTicket.VALID));
        usages.reserve(bike.usage(), ticket.rentRequestId(), now);
        bikes.removeFromStock(bike, now);
        return true;
    }

    /** 대여 요청도 대여도 없는 자전거인지. 이런 자전거가 열려 있으면 무단 열림이다(E7). */
    boolean isUnused(String bikeNo) {
        return !IN_USE.contains(usages.get(bikeNo).status());
    }

    void leaveUnauthorizedOpen(String bikeNo, DeviceKey signer, OffsetDateTime receivedAt) {
        anomalies.insertIfAbsent(Anomaly.daily(
                AnomalyType.UNAUTHORIZED_OPEN,
                bikeNo,
                null,
                Map.of("origin", "DEVICE_RESPONSE", "deviceKey", signer.toString()),
                receivedAt));
    }
}
