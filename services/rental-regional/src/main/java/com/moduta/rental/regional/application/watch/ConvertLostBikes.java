package com.moduta.rental.regional.application.watch;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.bike.BikeLocks;
import com.moduta.rental.regional.application.bike.InspectionRequests;
import com.moduta.rental.regional.application.bike.LockedBike;
import com.moduta.rental.regional.application.schedule.StepFailures;
import com.moduta.rental.regional.domain.bike.BikeSignalRepository;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.copy.PolicyCopyRepository;
import com.moduta.rental.regional.domain.copy.PolicyVersion;
import com.moduta.rental.regional.domain.outage.CommOutageRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-RNT-20 단말 상태 감시(신호 끊김과 자동 분실). 위치를 오래 모르는 대기 자전거를 미회수(분실)로 바꾸고, 나머지 자전거에는 신호 끊김 표시만 한다.
 *
 * <p>자전거마다 트랜잭션을 나눠 한 대가 실패해도 나머지는 처리한다. 자전거를 잠근 뒤 이용 상태와 마지막 위치 확인 시각을 다시 보므로, 그사이 대여나 수거가 되거나 단말
 * 증거가 왔으면 바꾸지 않는다(E3).
 */
@Service
@RequiredArgsConstructor
public class ConvertLostBikes {

    /**
     * 정책 사본에 분실 기준이 없을 때의 값(D-RNT-245)
     *
     * <p>분실 기준은 1시간 단위라 '상태 보고 주기 × 2 + 5분'(25분)보다 항상 길다. 그래서 둘 가운데 긴 쪽을 따로 고르지 않는다.
     */
    private static final int DEFAULT_LOSS_HOURS = 24;

    private final CommOutages commOutages;
    private final CommOutageRepository outages;
    private final BikeSignalRepository signals;
    private final PolicyCopyRepository policies;
    private final BikeLocks bikes;
    private final BikeUsageRepository usages;
    private final InspectionRequests inspections;
    private final TransactionTemplate transaction;
    private final DatabaseTime databaseTime;

    public void execute() {
        boolean isOutage = commOutages.judge();
        OffsetDateTime now = now();
        int lossHours = policies.findCurrent(now).map(PolicyVersion::lossHours).orElse(DEFAULT_LOSS_HOURS);
        StepFailures failures = new StepFailures();
        if (!isOutage) {
            for (String bikeNo : signals.findLostIdle(lossHours, now)) {
                failures.run(
                        "자동 분실 " + bikeNo,
                        () -> transaction.executeWithoutResult(status -> convert(bikeNo, lossHours)));
            }
        }
        failures.run(
                "신호 끊김 표시",
                () -> transaction.executeWithoutResult(status -> signals.refreshSignalLost(lossHours, now)));
        failures.throwIfAny();
    }

    private void convert(String bikeNo, int lossHours) {
        LockedBike bike = bikes.lock(bikeNo).orElseThrow();
        OffsetDateTime now = now();
        if (outages.isOngoing() || !signals.isLostIdle(bikeNo, lossHours, now)) {
            return;
        }
        usages.loseBySignal(bike.usage(), now);
        inspections.requestIfAbsent(bikeNo, "COMM_FAULT", now);
        bikes.removeFromStock(bike, now);
    }

    private OffsetDateTime now() {
        return databaseTime.now().atOffset(ZoneOffset.UTC);
    }
}
