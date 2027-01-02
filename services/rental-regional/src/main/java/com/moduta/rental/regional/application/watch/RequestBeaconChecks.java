package com.moduta.rental.regional.application.watch;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.port.BeaconCheckEventPort;
import com.moduta.rental.regional.application.schedule.StepFailures;
import com.moduta.rental.regional.domain.anomaly.Anomaly;
import com.moduta.rental.regional.domain.anomaly.AnomalyRepository;
import com.moduta.rental.regional.domain.beacon.BeaconCheckNoticeRepository;
import com.moduta.rental.regional.domain.beacon.BeaconDenial;
import com.moduta.rental.regional.domain.beacon.BeaconSuspicion;
import com.moduta.rental.regional.domain.copy.StationCopyRepository;
import com.moduta.rental.regional.domain.lock.LockJudgementRepository;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-RNT-20 단말 상태 감시(비콘 이상 의심). 비콘 때문에 반납하지 못한 잠금이 한 대여소에 몰리면 station에 점검을 요청하고 예외 목록에 올린다.
 *
 * <p>대여소마다 트랜잭션을 나눠 한 곳이 실패해도 나머지는 요청한다. 실패한 곳은 다음 회차가 다시 찾고, 보낸 곳은 다시 찾아도 날짜마다 한 번만 보낸다.
 */
@Service
@RequiredArgsConstructor
public class RequestBeaconChecks {

    /** 잠금을 읽는 기간. 1시간 안에 모인 잠금을 기준을 채운 뒤 1시간 동안 다시 찾을 수 있다(D-RNT-250). */
    private static final Duration READ_FOR = Duration.ofHours(2);

    private final LockJudgementRepository judgements;
    private final StationCopyRepository stations;
    private final BeaconCheckNoticeRepository notices;
    private final BeaconCheckEventPort events;
    private final AnomalyRepository anomalies;
    private final TransactionTemplate transaction;
    private final DatabaseTime databaseTime;

    public void execute() {
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        List<BeaconDenial> denials = judgements.findBeaconDenials(now.minus(READ_FOR), now);
        StepFailures failures = new StepFailures();
        BeaconSuspicion.findByStation(denials, stations.findOperating())
                .forEach((stationId, suspicions) -> failures.run(
                        "비콘 이상 의심 " + stationId,
                        () -> transaction.executeWithoutResult(status -> request(suspicions, now))));
        failures.throwIfAny();
    }

    /** 먼저 충족된 종류만 보내고, 같은 날의 다른 종류는 예외 목록에만 남긴다(D-RNT-156). */
    private void request(List<BeaconSuspicion> suspicions, OffsetDateTime now) {
        for (BeaconSuspicion suspicion : suspicions) {
            if (notices.insertIfAbsent(suspicion)) {
                events.publish(suspicion, now);
            }
            anomalies.insertIfAbsent(Anomaly.beaconSuspect(suspicion, now));
        }
    }
}
