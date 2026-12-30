package com.moduta.rental.regional.application.ride;

import com.moduta.rental.regional.application.bike.BikeLocks;
import com.moduta.rental.regional.domain.anomaly.Anomaly;
import com.moduta.rental.regional.domain.anomaly.AnomalyRepository;
import com.moduta.rental.regional.domain.anomaly.AnomalyType;
import com.moduta.rental.regional.domain.bike.BikeUsage;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.device.DeviceEventRepository;
import com.moduta.rental.regional.domain.device.EventHandling;
import com.moduta.rental.regional.domain.device.RideEvent;
import com.moduta.rental.regional.domain.device.TimeRange;
import com.moduta.rental.regional.domain.device.UnlockRecord;
import com.moduta.rental.regional.domain.device.UnlockResult;
import com.moduta.rental.regional.domain.lock.LockJudgementRepository;
import com.moduta.rental.regional.domain.rental.Rental;
import com.moduta.rental.regional.domain.rental.RentalRepository;
import com.moduta.rental.regional.domain.templock.TempUnlockRequestRepository;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * F-RNT-04 임시잠금 해제(4단계, A1-5, E3·E4·E7). 단말이 알린 해제로 이용 상태를 대여 중으로 되돌린다.
 *
 * <p>부르는 쪽이 단말의 행, 대여 요청, 대여를 차례로 잠근 트랜잭션에서 부른다.
 */
@Component
@RequiredArgsConstructor
public class TempUnlockJudge {

    private final RentalRepository rentals;
    private final BikeLocks bikes;
    private final BikeUsageRepository usages;
    private final LockJudgementRepository judgements;
    private final DeviceEventRepository deviceEvents;
    private final TempUnlockRequestRepository unlockRequests;
    private final RideStateOrder order;
    private final AnomalyRepository anomalies;

    /** 세션 키로 푼 사건. 요청을 만들지 않으므로 이용 상태만 바꾼다(D-RNT-27). */
    public EventHandling judgeSessionUnlock(RideEvent event, UnlockResult result, OffsetDateTime now) {
        if (result == UnlockResult.OPEN_CONFIRMED) {
            return open(event, now);
        }
        anomalies.insertIfAbsent(Anomaly.once(
                AnomalyType.SENSOR_ERROR,
                event.bikeNo(),
                null,
                event.rentalId(),
                Map.of("eventSeq", event.ref().eventSeq()),
                now));
        return EventHandling.RECORDED;
    }

    /** 예비 경로의 해제 결과 사건 */
    public EventHandling judgeResult(RideEvent event, UnlockRecord unlock, OffsetDateTime now) {
        judgeRecord(unlock, false, event.bikeNo(), now);
        return unlock.result() == UnlockResult.OPEN_CONFIRMED ? open(event, now) : EventHandling.RECORDED;
    }

    /**
     * 단말 응답이나 상태 보고에 실린 예비 경로의 해제 기록.
     *
     * <p>열림을 확인한 기록이면 요청만 해제됨으로 바꾼다. 이용 상태는 앞뒤를 가릴 순번이 있는 사건으로 바꾸고, 그 사건은 기록보다 먼저 처리한다.
     *
     * @param isOwnOpen 이 대여의 자전거가 지금 열려 있는지
     */
    public void judgeRecord(UnlockRecord unlock, boolean isOwnOpen, String bikeNo, OffsetDateTime now) {
        String unlockRequestId = unlock.requestId();
        switch (unlock.result()) {
            case OPEN_CONFIRMED -> unlockRequests.markUnlocked(unlockRequestId, now);
            case SENSOR_ERROR ->
                anomalies.insertIfAbsent(Anomaly.perRequest(
                        AnomalyType.SENSOR_ERROR,
                        bikeNo,
                        unlockRequestId,
                        Map.of("result", unlock.result().name()),
                        now));
            case NONE -> {
                if (unlock.isExecuted() && isOwnOpen) {
                    openByExecution(unlockRequestId, now);
                }
            }
        }
    }

    /** 실행만 하고 열려 있으면 결과를 남기기 전에 재부팅한 것으로 본다. 해제 결과가 없으므로 해제 실행이 풀린 기록이 된다(ERD 3.18). */
    private void openByExecution(String unlockRequestId, OffsetDateTime now) {
        Optional<RideEvent> execution = deviceEvents.findTempUnlockExecution(unlockRequestId);
        execution.ifPresent(event -> {
            unlockRequests.markUnlocked(unlockRequestId, now);
            open(event, now);
            deviceEvents.markApplied(event.ref());
        });
    }

    private EventHandling open(RideEvent event, OffsetDateTime now) {
        // 열림을 확정하지 못한 대여 요청이면 대여가 없다. 기록만 한다
        @Nullable Rental rental = rentals.findForUpdate(event.rentalId()).orElse(null);
        if (rental == null) {
            return EventHandling.RECORDED;
        }
        if (rental.isEnded()) {
            return openAfterEnd(rental, event, now);
        }
        BikeUsage usage = bikes.lock(rental.bikeNo()).orElseThrow().usage();
        if (order.isStale(usage, event.ref())) {
            return EventHandling.STALE;
        }
        usages.unlockTemporarily(usage, rental.rentalId(), event.ref(), now);
        return EventHandling.APPLIED;
    }

    private EventHandling openAfterEnd(Rental rental, RideEvent event, OffsetDateTime now) {
        OffsetDateTime endedAt = Objects.requireNonNull(rental.endedAt());
        @Nullable TimeRange occurred = event.occurred();
        boolean isBeforeEnd = occurred != null && occurred.from().isBefore(endedAt);
        if (isBeforeEnd || judgements.hasReturnAfter(rental.rentalId(), event.ref())) {
            return EventHandling.STALE;
        }
        anomalies.insertIfAbsent(Anomaly.once(
                AnomalyType.UNLOCK_AFTER_END,
                rental.bikeNo(),
                null,
                rental.rentalId(),
                Map.of("eventSeq", event.ref().eventSeq(), "endedAt", endedAt),
                now));
        return EventHandling.RECORDED;
    }
}
