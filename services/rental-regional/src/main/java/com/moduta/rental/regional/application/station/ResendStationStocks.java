package com.moduta.rental.regional.application.station;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.port.StationStockEventPort;
import com.moduta.rental.regional.application.schedule.StepFailures;
import com.moduta.rental.regional.domain.anomaly.Anomaly;
import com.moduta.rental.regional.domain.anomaly.AnomalyRepository;
import com.moduta.rental.regional.domain.station.StationStock;
import com.moduta.rental.regional.domain.station.StationStockRepository;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-RNT-30 대여소별 재고 다시 보내기. 대여소마다 빌릴 수 있는 자전거를 다시 세어 보내고, 저장된 수량이 어긋났으면 바로잡는다.
 *
 * <p>대여소마다 트랜잭션을 나눠 한 곳이 실패해도 나머지는 보낸다. 실패한 곳은 다시 센 시각도 남지 않아 다음 회차에 다시 보낸다(E2).
 */
@Service
@RequiredArgsConstructor
public class ResendStationStocks {

    /** 이보다 최근에 다시 센 대여소는 건너뛴다. 주기(1시간)보다 짧아야 다음 회차를 거르지 않는다(ERD 3.24). */
    private static final Duration MIN_INTERVAL = Duration.ofMinutes(50);

    private final StationStockRepository stocks;
    private final StationStockEventPort events;
    private final AnomalyRepository anomalies;
    private final TransactionTemplate transaction;
    private final DatabaseTime databaseTime;

    /** 보내지 못한 대여소가 있으면 나머지를 모두 보낸 뒤 던진다. 주기 작업 지표에 실패로 남는다. */
    public void execute() {
        stocks.createMissing(now());
        StepFailures failures = new StepFailures();
        for (String stationId : stocks.findNotClosed()) {
            failures.run(
                    "대여소별 재고 다시 보내기 " + stationId, () -> transaction.executeWithoutResult(status -> resend(stationId)));
        }
        failures.throwIfAny();
    }

    private void resend(String stationId) {
        stocks.lock(stationId);
        OffsetDateTime now = now();
        Optional<StationStock> marked = stocks.markRecounted(stationId, now, now.minus(MIN_INTERVAL));
        if (marked.isEmpty()) {
            return;
        }
        StationStock saved = marked.get();
        int count = stocks.countRentable(stationId);
        if (count != saved.availableCount()) {
            StationStock corrected = stocks.correct(stationId, count, now);
            events.publishChanged(corrected);
            anomalies.insertIfAbsent(Anomaly.stockMismatch(saved.availableCount(), corrected));
        } else if (saved.stockSeq() > 0) {
            events.publishAgain(saved, now);
        }
    }

    private OffsetDateTime now() {
        return databaseTime.now().atOffset(ZoneOffset.UTC);
    }
}
