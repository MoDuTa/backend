package com.moduta.rental.regional.application.watch;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.schedule.StepFailures;
import com.moduta.rental.regional.domain.anomaly.Anomaly;
import com.moduta.rental.regional.domain.anomaly.AnomalyRepository;
import com.moduta.rental.regional.domain.beacon.BeaconDenial;
import com.moduta.rental.regional.domain.beacon.BeaconScanFault;
import com.moduta.rental.regional.domain.copy.StationCopyRepository;
import com.moduta.rental.regional.domain.lock.LockJudgementRepository;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-RNT-20 단말 상태 감시(단말 비콘 인식 이상). 하루에 대여소 여러 곳에서 비콘을 인식하지 못한 자전거를 예외 목록에 올린다. */
@Service
@RequiredArgsConstructor
public class ReportBeaconScanFaults {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    /** 전날과 그 전날을 본다. 전날 회차가 실패했거나 돌지 못한 날을 메운다(D-RNT-251). */
    private static final int COUNTED_DAYS = 2;

    private final LockJudgementRepository judgements;
    private final StationCopyRepository stations;
    private final AnomalyRepository anomalies;
    private final TransactionTemplate transaction;
    private final DatabaseTime databaseTime;

    public void execute() {
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        ZonedDateTime today = now.atZoneSameInstant(KOREA).toLocalDate().atStartOfDay(KOREA);
        List<BeaconDenial> denials = judgements.findBeaconDenials(
                today.minusDays(COUNTED_DAYS).toOffsetDateTime(), today.toOffsetDateTime());
        StepFailures failures = new StepFailures();
        for (BeaconScanFault fault : BeaconScanFault.findAll(denials, stations.findOperating())) {
            failures.run(
                    "단말 비콘 인식 이상 " + fault.bikeNo(),
                    () -> transaction.executeWithoutResult(
                            status -> anomalies.insertIfAbsent(Anomaly.beaconScanFault(fault, now))));
        }
        failures.throwIfAny();
    }
}
