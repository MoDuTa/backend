package com.moduta.prediction.infra.scheduler;

import com.moduta.prediction.application.export.ExportAiFiles;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-PRD-08 AI팀 자료 내보내기를 하루 한 번 시작한다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class ExportAiFilesScheduler {

    private final ExportAiFiles exportAiFiles;

    @Scheduled(cron = "${moduta.prediction.export-cron:0 0 3 * * *}", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-PRD-08", lockAtLeastFor = "1m", lockAtMostFor = "30m")
    public void run() {
        exportAiFiles.execute();
    }
}
