package com.moduta.prediction.application.refresh;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

/** 서로 기다리지 않는 일을 함께 하고 모두 끝날 때까지 기다린다. 하나가 실패해도 나머지는 계속한다. */
@Slf4j
@Component
class ParallelTasks {

    void run(List<Runnable> tasks) {
        Map<String, String> context = MDC.getCopyOfContextMap();
        try (ExecutorService executor = Executors.newFixedThreadPool(
                tasks.size(), Thread.ofPlatform().name("refresh-", 0).factory())) {
            tasks.forEach(task -> executor.execute(() -> {
                if (context != null) {
                    MDC.setContextMap(context);
                }
                runLogged(task);
            }));
        }
    }

    private static void runLogged(Runnable task) {
        try {
            task.run();
        } catch (RuntimeException e) {
            log.error("예측 갱신의 일부를 끝내지 못했습니다. 진행 중으로 남은 호출은 다음 회차가 닫습니다", e);
        }
    }
}
