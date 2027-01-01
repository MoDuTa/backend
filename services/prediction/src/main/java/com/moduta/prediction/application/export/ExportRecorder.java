package com.moduta.prediction.application.export;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.prediction.application.port.OpsAlertPort;
import com.moduta.prediction.domain.export.ExportOutcome;
import com.moduta.prediction.domain.export.ExportRunRepository;
import com.moduta.prediction.domain.export.ExportType;
import com.moduta.prediction.domain.refresh.PredictionStateRepository;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** 자료와 날짜를 잡고 결과를 남긴다. 이틀 이어 실패하면 같은 트랜잭션에서 운영 경보를 요청한다(ERD 3.21, D-PRD-36). */
@Slf4j
@Component
@RequiredArgsConstructor
class ExportRecorder {

    private final ExportRunRepository runs;
    private final PredictionStateRepository state;
    private final OpsAlertPort opsAlert;
    private final TransactionTemplate transaction;
    private final DatabaseTime databaseTime;

    /** 이번 대상 날짜를 잡는다. 거짓이면 다른 pod가 이미 잡았거나 끝냈다. */
    boolean claim(ExportType type, LocalDate targetDate) {
        return Objects.requireNonNull(transaction.execute(status -> {
            OffsetDateTime now = now();
            // 아직 예측을 시작하지 않은 지자체는 경보를 보낸 날을 남길 행이 없다(ERD 3.8)
            state.insertIfAbsent(now);
            return runs.insertIfAbsent(type, targetDate, now) == 1;
        }));
    }

    /** 실패했거나 기록이 없는 지난 날짜를 잡는다. 거짓이면 그사이 다른 실행이 잡았거나 끝냈다. */
    boolean claimPast(ExportType type, LocalDate targetDate) {
        return Objects.requireNonNull(transaction.execute(status -> {
            OffsetDateTime now = now();
            return runs.restartIfFailed(type, targetDate, now) == 1 || runs.insertIfAbsent(type, targetDate, now) == 1;
        }));
    }

    List<LocalDate> findFailedOrMissing(ExportType type, LocalDate from, LocalDate until) {
        return runs.findFailedOrMissing(type, from, until);
    }

    /** 실행이 죽어 끝나지 않은 지난 날짜를 실패로 닫는다(E1). */
    void closeBefore(ExportType type, LocalDate targetDate, LocalDate today) {
        for (LocalDate unfinished : runs.findRunningBefore(type, targetDate)) {
            log.warn("끝나지 않은 내보내기를 실패로 닫습니다: {} {}", type, unfinished);
            finish(type, unfinished, ExportOutcome.failed(), today);
        }
    }

    /** 결과만 남긴다. 지난 날짜를 만들다 실패한 것만으로는 경보를 보내지 않는다. */
    void finishPast(ExportType type, LocalDate targetDate, ExportOutcome outcome) {
        transaction.executeWithoutResult(status -> finishIfRunning(type, targetDate, outcome, now()));
    }

    /**
     * 결과를 남기고, 바로 전날 치도 성공하지 못했으면 경보를 요청한다.
     *
     * @param today 실행하는 날. 자료마다 하루에 한 번만 보낸다
     */
    void finish(ExportType type, LocalDate targetDate, ExportOutcome outcome, LocalDate today) {
        transaction.executeWithoutResult(status -> {
            OffsetDateTime now = now();
            if (finishIfRunning(type, targetDate, outcome, now)
                    && outcome.status() == ExportOutcome.Status.FAILED
                    && runs.isUnsuccessful(type, targetDate.minusDays(1))
                    && state.saveExportAlertDateIfOlder(type, today) == 1) {
                opsAlert.requestExportAlert(type, targetDate, now);
            }
        });
    }

    private boolean finishIfRunning(ExportType type, LocalDate targetDate, ExportOutcome outcome, OffsetDateTime now) {
        if (runs.finishIfRunning(type, targetDate, outcome, now) == 0) {
            log.warn("이미 닫힌 내보내기라 결과를 남기지 않습니다: {} {} {}", type, targetDate, outcome);
            return false;
        }
        log.info("내보내기를 끝냈습니다: {} {} {}", type, targetDate, outcome);
        return true;
    }

    private OffsetDateTime now() {
        return databaseTime.now().atOffset(ZoneOffset.UTC);
    }
}
