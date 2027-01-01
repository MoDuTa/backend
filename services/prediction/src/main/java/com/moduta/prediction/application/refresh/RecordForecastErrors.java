package com.moduta.prediction.application.refresh;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.prediction.domain.forecast.ForecastErrorRepository;
import com.moduta.prediction.domain.refresh.EventBacklog;
import com.moduta.prediction.domain.refresh.PredictionStateRepository;
import com.moduta.prediction.domain.refresh.RefreshTiming;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** 구간이 끝난 예측값의 오차를 남긴다(F-PRD-05 7단계, R-PRD-07). 실패해도 갱신 결과는 바꾸지 않는다. */
@Slf4j
@Component
@RequiredArgsConstructor
class RecordForecastErrors {

    private final RefreshTiming timing;
    private final ForecastErrorRepository errors;
    private final PredictionStateRepository state;
    private final TransactionTemplate transaction;
    private final DatabaseTime databaseTime;

    /** 이벤트가 밀린 회차에는 남기지 않는다. 따라잡은 뒤의 첫 회차가 이른 것부터 이어서 남긴다(E14, D-PRD-44·45). */
    void execute(OffsetDateTime baseAt, EventBacklog backlog) {
        if (!backlog.isDone()) {
            log.warn("재고·이용 이벤트를 다 처리하지 못해 예측 오차를 다음 회차로 미룹니다: {} {}", baseAt, backlog);
            return;
        }
        OffsetDateTime dueAt = timing.errorDueAt(baseAt);
        OffsetDateTime stopAt = timing.errorStopAt(baseAt);
        try {
            for (OffsetDateTime round : errors.findDueRounds(state.findCollectStartedAt(), dueAt)) {
                if (!now().isBefore(stopAt)) {
                    log.warn("다음 회차가 곧 시작해 남은 예측 오차를 미룹니다. 이번에 멈춘 예측 회차: {}", round);
                    return;
                }
                save(round, dueAt);
            }
        } catch (RuntimeException e) {
            log.error("예측 오차를 남길 회차를 찾지 못했습니다. 다음 회차가 다시 합니다: {}", baseAt, e);
        }
    }

    private void save(OffsetDateTime round, OffsetDateTime dueAt) {
        try {
            transaction.executeWithoutResult(status -> errors.saveDue(round, dueAt, now()));
        } catch (RuntimeException e) {
            log.error("예측 오차를 남기지 못했습니다. 나머지를 계속하고 다음 회차가 다시 합니다: {}", round, e);
        }
    }

    private OffsetDateTime now() {
        return databaseTime.now().atOffset(ZoneOffset.UTC);
    }
}
