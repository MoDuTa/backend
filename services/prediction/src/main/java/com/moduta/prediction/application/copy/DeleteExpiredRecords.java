package com.moduta.prediction.application.copy;

import com.moduta.prediction.domain.copy.CopySyncRunRepository;
import com.moduta.prediction.domain.export.ExportRunRepository;
import com.moduta.prediction.domain.refresh.RefreshRunRepository;
import com.moduta.prediction.domain.relocation.RelocationDoneRepository;
import com.moduta.prediction.domain.stock.StockHistoryRepository;
import com.moduta.prediction.domain.usage.UsageEventRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.function.IntSupplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * F-PRD-07 대여소 사본 대조(5단계). 보존 기간이 지난 기록을 지운다(ERD 6장).
 *
 * <p>한 트랜잭션으로 묶지 않는다. 표마다, 갱신 기록은 회차마다 따로 커밋해 하나가 실패해도 나머지를 지우고, 남은 것은 다음 날 지운다. 조건이 시각이라 두 pod가 함께 지워도 결과가 같다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeleteExpiredRecords {

    /** 90일(안). 예측값과 예측 오차의 90일은 AI팀과 합의한 값이다(D-PRD-10). */
    private static final int RETENTION_DAYS = 90;

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    private final StockHistoryRepository stockHistories;
    private final UsageEventRepository usages;
    private final RelocationDoneRepository relocations;
    private final RefreshRunRepository refreshRuns;
    private final CopySyncRunRepository copySyncRuns;
    private final ExportRunRepository exportRuns;
    private final Clock clock;

    public void execute() {
        OffsetDateTime time = OffsetDateTime.now(clock).minusDays(RETENTION_DAYS);
        LocalDate date = LocalDate.now(clock.withZone(KOREA)).minusDays(RETENTION_DAYS);
        delete("재고 기록", () -> stockHistories.deleteBefore(time));
        delete("이용 기록", () -> usages.deleteBefore(time));
        delete("재배치 완료 기록", () -> relocations.deleteBefore(time));
        delete("사본 대조 기록", () -> copySyncRuns.deleteBefore(date));
        delete("내보내기 기록", () -> exportRuns.deleteBefore(date));
        delete("갱신 기록", () -> deleteRefreshRuns(time));
    }

    /** 회차 하나에 딸린 행이 많아 회차마다 따로 지운다. */
    private int deleteRefreshRuns(OffsetDateTime time) {
        int deletedCount = 0;
        for (OffsetDateTime baseAt : refreshRuns.findUnusedBefore(time)) {
            try {
                deletedCount += refreshRuns.delete(baseAt);
            } catch (RuntimeException e) {
                log.warn("보존 기간이 지난 회차를 지우지 못했습니다. 다음 날 다시 지웁니다: {}", baseAt, e);
            }
        }
        return deletedCount;
    }

    private static void delete(String name, IntSupplier action) {
        try {
            int deletedCount = action.getAsInt();
            if (deletedCount > 0) {
                log.info("보존 기간이 지난 {} {}건을 지웠습니다", name, deletedCount);
            }
        } catch (RuntimeException e) {
            log.warn("보존 기간이 지난 {}을 지우지 못했습니다. 다음 날 다시 지웁니다", name, e);
        }
    }
}
