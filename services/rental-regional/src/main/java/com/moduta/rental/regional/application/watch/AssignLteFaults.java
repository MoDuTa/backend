package com.moduta.rental.regional.application.watch;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.bike.BikeLocks;
import com.moduta.rental.regional.application.bike.InspectionRequests;
import com.moduta.rental.regional.application.bike.LockedBike;
import com.moduta.rental.regional.application.schedule.StepFailures;
import com.moduta.rental.regional.domain.anomaly.Anomaly;
import com.moduta.rental.regional.domain.anomaly.AnomalyRepository;
import com.moduta.rental.regional.domain.bike.BikeSignalRepository;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.bike.LteShadow;
import com.moduta.rental.regional.domain.bike.UsageRestrictionRepository;
import com.moduta.rental.regional.domain.outage.CommOutageRepository;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-RNT-20 단말 상태 감시(LTE 이상과 LTE 음영 의심). LTE가 끊긴 자전거의 새 대여를 막고, 되풀이해 끊기면 점검도 요청한다.
 *
 * <p>자전거마다 트랜잭션을 나눠 한 대가 실패해도 나머지는 처리한다. 단말 메시지도 자전거를 먼저 잠그므로, 잠근 뒤 마지막 LTE 수신 시각을 다시 보면 방금 온 메시지를
 * 놓치지 않는다.
 */
@Service
@RequiredArgsConstructor
public class AssignLteFaults {

    /** LTE 반복 끊김과 LTE 음영 의심의 기준(기능명세서 0.5, D-RNT-97·98) */
    private static final Duration COUNTED_FOR = Duration.ofDays(7);

    private static final int REPEAT_COUNT = 3;
    private static final int SHADOW_BIKE_COUNT = 3;

    private final CommOutages commOutages;
    private final CommOutageRepository outages;
    private final BikeSignalRepository signals;
    private final BikeLocks bikes;
    private final BikeUsageRepository usages;
    private final UsageRestrictionRepository restrictions;
    private final InspectionRequests inspections;
    private final AnomalyRepository anomalies;
    private final TransactionTemplate transaction;
    private final DatabaseTime databaseTime;

    public void execute() {
        if (commOutages.judge()) {
            return;
        }
        OffsetDateTime now = now();
        StepFailures failures = new StepFailures();
        for (String bikeNo : signals.findLteSilent(now.minus(CommOutages.LTE_SILENT_AFTER))) {
            failures.run("LTE 이상 " + bikeNo, () -> transaction.executeWithoutResult(status -> assign(bikeNo)));
        }
        // 이번 회차에 반복 끊김이 된 자전거까지 세도록 모두 지정한 뒤에 본다
        for (LteShadow shadow : restrictions.findLteShadows(
                SHADOW_BIKE_COUNT, now.minus(COUNTED_FOR), CommOutages.LTE_SILENT_AFTER, now)) {
            failures.run(
                    "LTE 음영 의심 " + shadow.stationId(),
                    () -> transaction.executeWithoutResult(status -> report(shadow, now)));
        }
        failures.throwIfAny();
    }

    private void assign(String bikeNo) {
        LockedBike bike = bikes.lock(bikeNo).orElseThrow();
        OffsetDateTime now = now();
        if (outages.isOngoing() || !signals.isLteSilent(bikeNo, now.minus(CommOutages.LTE_SILENT_AFTER))) {
            return;
        }
        Optional<Long> setSeq = inspections.requestIfAbsent(bikeNo, "LTE_FAULT", now);
        if (setSeq.isEmpty()) {
            return;
        }
        usages.markLteFault(bikeNo, now);
        if (restrictions.isLteRepeat(
                bikeNo, setSeq.get(), REPEAT_COUNT, now.minus(COUNTED_FOR), CommOutages.LTE_SILENT_AFTER, now)) {
            @Nullable String stationId = bike.usage().currentStationId();
            if (stationId != null) {
                restrictions.markRepeatStation(bikeNo, setSeq.get(), stationId);
            }
            inspections.requestIfAbsent(bikeNo, "COMM_FAULT", now);
        }
        bikes.removeFromStock(bike, now);
    }

    private void report(LteShadow shadow, OffsetDateTime now) {
        anomalies.insertIfAbsent(Anomaly.lteShadow(
                shadow.stationId(),
                shadow.lastRepeatedAt(),
                Map.of("bikeNos", shadow.bikeNos(), "lastRepeatedAt", shadow.lastRepeatedAt()),
                now));
    }

    private OffsetDateTime now() {
        return databaseTime.now().atOffset(ZoneOffset.UTC);
    }
}
