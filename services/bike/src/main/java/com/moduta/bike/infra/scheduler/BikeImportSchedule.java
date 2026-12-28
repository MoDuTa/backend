package com.moduta.bike.infra.scheduler;

import com.moduta.bike.application.ProcessBikeImports;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class BikeImportSchedule {
    private final ProcessBikeImports imports;
    // 작업 선점은 각 행의 FOR UPDATE SKIP LOCKED로 처리한다.
    @Scheduled(fixedDelayString = "${bike.import.delay:PT2S}")
    public void execute() {
        imports.execute();
    }
}
