package com.moduta.rental.regional.application.rent;

import com.moduta.rental.regional.application.bike.BikeLocks;
import com.moduta.rental.regional.application.bike.LockedBike;
import com.moduta.rental.regional.application.port.RentEventPort;
import com.moduta.rental.regional.application.port.RentEventPort.ReleaseReason;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.bike.UsageCause;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.copy.PolicyCopyRepository;
import com.moduta.rental.regional.domain.rent.AdminDecision;
import com.moduta.rental.regional.domain.rent.DecisionBasis;
import com.moduta.rental.regional.domain.rent.FailReason;
import com.moduta.rental.regional.domain.rent.RentRequest;
import com.moduta.rental.regional.domain.rent.RentRequestRepository;
import com.moduta.rental.regional.domain.rental.RentalRepository;
import com.moduta.rental.regional.domain.rental.StartedRental;
import com.moduta.rental.regional.domain.report.UserReportRepository;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * 대여 확정과 실패 확정(R-RNT-08). 승인, 증거 판정, 관리자 처리가 함께 쓴다.
 *
 * <p>대여 요청을 잠근 트랜잭션에서 부른다. 그다음 자전거 사본, 이용 정보, 재고 순으로 잠근다.
 */
@Component
@RequiredArgsConstructor
public class RentOutcomes {

    private final BikeLocks bikes;
    private final RentRequestRepository requests;
    private final RentalRepository rentals;
    private final PolicyCopyRepository policies;
    private final BikeUsageRepository usages;
    private final UserReportRepository reports;
    private final RentEventPort events;

    /**
     * 대여를 확정한다.
     *
     * @param userId 대여 요청의 이용자. 탈퇴 확정으로 지웠으면 확정하지 않으므로 반드시 있다
     * @param startedAt 열림에 쓴 허가값의 발급 시각. 알 수 없으면 마지막 허가값의 발급 시각(D-RNT-216)
     */
    public StartedRental confirm(
            RentRequest request,
            String userId,
            OffsetDateTime startedAt,
            DecisionBasis basis,
            @Nullable AdminDecision admin,
            OffsetDateTime now) {
        LockedBike bike = bikes.lock(request.bikeNo()).orElseThrow();
        requireBike(request, bike);
        StartedRental rental = new StartedRental(
                request.rentRequestId(),
                userId,
                request.bikeNo(),
                request.passId(),
                request.stationId(),
                startedAt,
                startedAt.plusMinutes(request.rideMinutes()));
        requests.confirm(request.rentRequestId(), basis, admin, now);
        rentals.insert(rental, policies.find(request.policyVersion()).orElse(null));
        holdTheftIfReported(rental.rentalId());
        UsageCause cause = request.isPending() ? UsageCause.RENT_CONFIRMED : UsageCause.LATE_OPEN;
        usages.startRide(bike.usage(), rental.rentalId(), cause, now);
        // 실패로 정하면서 대기로 되돌린 자전거는 재고에 다시 세어져 있다
        bikes.removeFromStock(bike, now);
        events.publishConfirmed(rental, userId);
        return rental;
    }

    /** 확정하기 전에 잠금 해제 실패를 신고한 대여 요청이면 신고가 나중에 온 것과 같게 도난 보류를 건다(D-RNT-247). */
    private void holdTheftIfReported(String rentalId) {
        if (reports.holdTheftIfReceived(rentalId) > 0) {
            rentals.holdTheftIfOpen(rentalId);
        }
    }

    /** 해제 대기 대여 요청을 실패로 정하고 자전거, 이용권 사용 표시, 이용자 자리를 놓아준다. */
    public void fail(
            RentRequest request,
            DecisionBasis basis,
            FailReason reason,
            @Nullable AdminDecision admin,
            OffsetDateTime now) {
        LockedBike bike = bikes.lock(request.bikeNo()).orElseThrow();
        requireBike(request, bike);
        requests.fail(request.rentRequestId(), basis, reason, admin, now);
        requests.saveRejected(request.rentRequestId(), reason);
        usages.cancelReservation(bike.usage(), request.rentRequestId(), now);
        String stationId = bike.usage().currentStationId();
        if (stationId != null && bike.canBeRentedWhenIdle()) {
            bikes.addToStock(stationId, now);
        }
        releaseSlot(request, ReleaseReason.REQUEST_FAILED, now);
        events.publishPassMarkReleased(request, reason, now);
    }

    /** 확정하지 않은 대여 요청의 자리를 비운다. 탈퇴 확정으로 회원 번호를 지웠으면 풀 자리가 없어 보내지 않는다(D-RNT-199). */
    public void releaseSlot(RentRequest request, ReleaseReason reason, OffsetDateTime now) {
        String userId = request.userId();
        if (userId != null) {
            int slotSeq = requests.raiseSlotSeq(request.rentRequestId());
            events.publishSlotReleased(userId, request.rentRequestId(), reason, slotSeq, now);
        }
    }

    /** 해제 대기면 이 요청이 선점한 자전거, 실패면 되돌린 뒤 바뀌지 않은 대기 자전거여야 한다. */
    private static void requireBike(RentRequest request, LockedBike bike) {
        boolean isExpected = request.isPending()
                ? request.rentRequestId().equals(bike.usage().rentRequestId())
                : bike.usage().status() == UsageStatus.IDLE;
        if (!isExpected) {
            throw new IllegalStateException("대여 요청과 자전거의 상태가 맞지 않습니다: " + request.rentRequestId());
        }
    }
}
