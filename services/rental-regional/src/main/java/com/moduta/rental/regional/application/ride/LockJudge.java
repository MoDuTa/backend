package com.moduta.rental.regional.application.ride;

import com.moduta.rental.regional.application.bike.BikeLocks;
import com.moduta.rental.regional.application.bike.LockedBike;
import com.moduta.rental.regional.application.copy.dto.SyncBlockedCopyCommand;
import com.moduta.rental.regional.domain.anomaly.Anomaly;
import com.moduta.rental.regional.domain.anomaly.AnomalyRepository;
import com.moduta.rental.regional.domain.anomaly.AnomalyType;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.device.EventHandling;
import com.moduta.rental.regional.domain.device.LockRecord;
import com.moduta.rental.regional.domain.device.RideEvent;
import com.moduta.rental.regional.domain.lock.DenyReason;
import com.moduta.rental.regional.domain.lock.LockJudgement;
import com.moduta.rental.regional.domain.lock.LockJudgementRepository;
import com.moduta.rental.regional.domain.lock.LockResult;
import com.moduta.rental.regional.domain.lock.ReturnVerdict;
import com.moduta.rental.regional.domain.rent.RentRequestRepository;
import com.moduta.rental.regional.domain.rental.EndReason;
import com.moduta.rental.regional.domain.rental.Rental;
import com.moduta.rental.regional.domain.rental.RentalRepository;
import com.moduta.rental.regional.domain.rental.RideEnd;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * F-RNT-03 자전거 반납(4·5단계, A1, A3, E1~E4·E6). 대여 번호가 담긴 잠금 한 건을 한 번만 판정한다.
 *
 * <p>부르는 쪽이 단말의 행, 대여 요청, 대여를 차례로 잠근 트랜잭션에서 부른다. 그 뒤에 자전거를 잠근다.
 */
@Component
@RequiredArgsConstructor
public class LockJudge {

    private final RentalRepository rentals;
    private final RentRequestRepository rentRequests;
    private final BikeLocks bikes;
    private final BikeUsageRepository usages;
    private final LockJudgementRepository judgements;
    private final ReturnJudge returns;
    private final LockTimes lockTimes;
    private final RideStateOrder order;
    private final RideEnding endings;
    private final TheftReturn theftReturns;
    private final RideNotices notices;
    private final AnomalyRepository anomalies;
    private final ApplicationEventPublisher events;

    /**
     * 판정한 결과.
     *
     * @param handling 사건을 저장할 때 남길 처리 결과
     * @param lateLock 관리자 반납 보정으로 끝난 대여의 잠금. 함께 온 증거를 모두 판정한 뒤 {@link AdminReturnCorrection}이 마저 본다
     */
    public record Judged(EventHandling handling, @Nullable LateLock lateLock) {

        public static Judged of(EventHandling handling) {
            return new Judged(handling, null);
        }
    }

    /** 대여로 확정한 번호의 잠금을 판정한다. */
    public Judged judge(RideEvent event, LockRecord lock, OffsetDateTime now) {
        Rental rental = rentals.findForUpdate(event.rentalId()).orElseThrow();
        if (!lock.isLeverLocked()) {
            return Judged.of(judgeIncomplete(rental, event, now));
        }
        LockTime time = lockTimes.find(rental, event);
        LockedBike bike = bikes.lock(rental.bikeNo()).orElseThrow();
        Attempt attempt = new Attempt(rental, event, lock, returns.judge(lock), time, bike, now);
        return rental.isEnded() ? judgeEnded(attempt) : Judged.of(judgeOpen(attempt));
    }

    /** 덜 잠긴 잠금은 판정하지 않고 알리기만 한다(E1). 그 뒤에 잠그거나 푼 사건을 이미 반영했으면 지난 일이라 알리지 않는다. */
    private EventHandling judgeIncomplete(Rental rental, RideEvent event, OffsetDateTime now) {
        if (rental.isEnded()) {
            return EventHandling.RECORDED;
        }
        LockedBike bike = bikes.lock(rental.bikeNo()).orElseThrow();
        if (order.isStale(bike.usage(), event.ref())) {
            return EventHandling.STALE;
        }
        notices.sendLockIncomplete(rental, event, now);
        return EventHandling.RECORDED;
    }

    /** 잠금 한 건을 판정하는 동안 쓰는 값 */
    private record Attempt(
            Rental rental,
            RideEvent event,
            LockRecord lock,
            ReturnVerdict verdict,
            LockTime time,
            LockedBike bike,
            OffsetDateTime now) {}

    private EventHandling judgeOpen(Attempt attempt) {
        if (order.isStale(attempt.bike().usage(), attempt.event().ref())) {
            save(attempt, LockResult.RECORDED);
            return EventHandling.STALE;
        }
        lockTimes.leaveGap(attempt.rental(), attempt.event(), attempt.time(), attempt.now());
        if (attempt.verdict().isReturnable()) {
            finish(attempt);
        } else {
            deny(attempt, Objects.requireNonNull(attempt.verdict().denyReason()));
        }
        return EventHandling.APPLIED;
    }

    private void finish(Attempt attempt) {
        Rental rental = attempt.rental();
        RideEvent event = attempt.event();
        OffsetDateTime now = attempt.now();
        String stationId = Objects.requireNonNull(attempt.verdict().stationId());
        RideEnd end = RideEnd.of(rental, EndReason.RETURNED, attempt.time().lockedAt(), stationId);
        save(attempt, LockResult.RETURNED);
        Optional<Integer> fee = endings.end(rental, end, now);
        usages.finishRide(attempt.bike().usage(), rental.rentalId(), stationId, event.ref(), now);
        if (attempt.bike().canBeRentedWhenIdle()) {
            bikes.addToStock(stationId, now);
        }
        leaveGpsShort(attempt);
        boolean isSlotRetaken =
                rentRequests.find(rental.rentalId()).orElseThrow().slotSeq() > 0;
        notices.sendReturnDone(rental, end, fee.orElse(null), isSlotRetaken ? null : event.receivedAt(), now);
    }

    private void deny(Attempt attempt, DenyReason reason) {
        Rental rental = attempt.rental();
        RideEvent event = attempt.event();
        save(attempt, LockResult.TEMP_LOCKED);
        usages.lockTemporarily(attempt.bike().usage(), rental.rentalId(), event.ref(), attempt.now());
        notices.sendReturnDenied(rental, event, reason, attempt.lock().isSessionDiscarded(), attempt.now());
        switch (reason) {
            case BEACON_UNKNOWN -> {
                leaveVerdict(attempt, AnomalyType.BEACON_NOT_INSTALLED);
                events.publishEvent(SyncBlockedCopyCommand.beacon(
                        Objects.requireNonNull(attempt.verdict().beaconId())));
            }
            case STATION_CLOSED ->
                events.publishEvent(SyncBlockedCopyCommand.station(
                        Objects.requireNonNull(attempt.verdict().stationId())));
            case GPS_TOO_FAR -> leaveVerdict(attempt, AnomalyType.GPS_TOO_FAR);
            case NO_BEACON, OTHER_TENANT -> {}
        }
    }

    private Judged judgeEnded(Attempt attempt) {
        Rental rental = attempt.rental();
        RideEvent event = attempt.event();
        if (rental.endReason() == EndReason.THEFT_CONVERTED && attempt.verdict().isReturnable()) {
            lockTimes.leaveGap(rental, event, attempt.time(), attempt.now());
            save(attempt, LockResult.RETURNED);
            theftReturns.accept(
                    rental,
                    attempt.bike(),
                    attempt.time().lockedAt(),
                    Objects.requireNonNull(attempt.verdict().stationId()),
                    attempt.now());
            leaveGpsShort(attempt);
            return Judged.of(EventHandling.APPLIED);
        }
        boolean isBeforeReturn = judgements.hasReturnAfter(rental.rentalId(), event.ref());
        save(attempt, LockResult.RECORDED);
        if (isBeforeReturn) {
            return Judged.of(EventHandling.STALE);
        }
        if (rental.endReason() == EndReason.ADMIN_RETURN) {
            return new Judged(EventHandling.RECORDED, new LateLock(event, attempt.time()));
        }
        anomalies.insertIfAbsent(LateLock.anomaly(rental, event, attempt.time(), attempt.now()));
        return Judged.of(EventHandling.RECORDED);
    }

    private void save(Attempt attempt, LockResult result) {
        judgements.insert(new LockJudgement(
                attempt.event().ref(),
                attempt.rental().bikeNo(),
                attempt.rental().rentalId(),
                result,
                attempt.verdict(),
                attempt.lock().otherBeacon(),
                attempt.time().lockedAt(),
                attempt.now()));
    }

    /** 위치를 확인하지 못한 채 반납으로 받았다(E6). */
    private void leaveGpsShort(Attempt attempt) {
        if (attempt.verdict().isGpsShort()) {
            leaveVerdict(attempt, AnomalyType.GPS_SHORT);
        }
    }

    private void leaveVerdict(Attempt attempt, AnomalyType type) {
        ReturnVerdict verdict = attempt.verdict();
        // 값이 null인 항목도 담으므로 Map.of를 쓰지 않는다
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("eventSeq", attempt.event().ref().eventSeq());
        evidence.put("beaconId", verdict.beaconId());
        evidence.put("usableGpsCount", verdict.position().usableCount());
        evidence.put("distanceM", verdict.distanceM());
        anomalies.insertIfAbsent(Anomaly.once(
                type,
                attempt.rental().bikeNo(),
                verdict.stationId(),
                attempt.rental().rentalId(),
                evidence,
                attempt.now()));
    }
}
