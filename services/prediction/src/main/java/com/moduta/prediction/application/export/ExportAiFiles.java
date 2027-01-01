package com.moduta.prediction.application.export;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.prediction.domain.export.ExportOutcome;
import com.moduta.prediction.domain.export.ExportSchedule;
import com.moduta.prediction.domain.export.ExportType;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * F-PRD-08 AI팀 자료 내보내기
 *
 * <p>이번 대상 날짜를 먼저 잡은 pod만 그 자료를 만든다. 지난 날짜를 닫거나 만드는 것도 그 pod만 한다. 마감이 있는 대여소 기준정보를 먼저 만들고, 한 자료가 실패해도
 * 다른 자료는 계속한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExportAiFiles {

    private final ExportSchedule schedule;
    private final ExportRecorder recorder;
    private final StationMasterExport stationMaster;
    private final ForecastErrorExport forecastErrors;
    private final DatabaseTime databaseTime;

    public void execute() {
        LocalDate today = schedule.dateOf(databaseTime.now().atOffset(ZoneOffset.UTC));
        attempt("대여소 기준정보 파일", () -> exportStationMaster(today));
        attempt("예측 오차 자료", () -> exportForecastErrors(today));
    }

    private void exportStationMaster(LocalDate today) {
        ExportType type = ExportType.STATION_MASTER;
        if (!recorder.claim(type, today)) {
            log.info("이미 잡았거나 끝난 내보내기입니다: {} {}", type, today);
            return;
        }
        attempt("지난 기준정보 닫기", () -> recorder.closeBefore(type, today, today));
        recorder.finish(type, today, make(type, today, stationMaster::export), today);
    }

    private void exportForecastErrors(LocalDate today) {
        ExportType type = ExportType.FORECAST_ERROR;
        LocalDate yesterday = today.minusDays(1);
        if (!recorder.claim(type, yesterday)) {
            log.info("이미 잡았거나 끝난 내보내기입니다: {} {}", type, yesterday);
            return;
        }
        attempt("지난 예측 오차 자료 닫기", () -> recorder.closeBefore(type, yesterday, today));
        attempt("빠진 예측 오차 자료 만들기", () -> exportPastForecastErrors(today, yesterday));
        recorder.finish(type, yesterday, make(type, yesterday, forecastErrors::export), today);
    }

    /** 실패한 날짜와, 그날 실행하지 못해 기록이 없는 날짜(E5)를 이른 것부터 만든다. */
    private void exportPastForecastErrors(LocalDate today, LocalDate yesterday) {
        ExportType type = ExportType.FORECAST_ERROR;
        for (LocalDate past : recorder.findFailedOrMissing(type, schedule.pastFrom(today), yesterday)) {
            if (recorder.claimPast(type, past)) {
                recorder.finishPast(type, past, make(type, past, forecastErrors::export));
            }
        }
    }

    private static ExportOutcome make(
            ExportType type, LocalDate targetDate, Function<LocalDate, ExportOutcome> export) {
        try {
            return export.apply(targetDate);
        } catch (RuntimeException e) {
            log.error("AI팀 자료를 내보내지 못했습니다: {} {}", type, targetDate, e);
            return ExportOutcome.failed();
        }
    }

    /** 기록을 남기지 못할 만큼 DB가 불안해도 나머지 일은 해 본다. 끝나지 않은 행은 다음 날 닫는다. */
    private static void attempt(String name, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException e) {
            log.error("내보내기의 한 단계를 끝내지 못했습니다: {}", name, e);
        }
    }
}
