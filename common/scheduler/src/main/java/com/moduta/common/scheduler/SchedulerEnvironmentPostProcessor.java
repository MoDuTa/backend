package com.moduta.common.scheduler;

import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/** 주기 작업 스레드 수의 기본값(안). 하나면 오래 걸리는 작업 하나가 1분 주기 작업을 모두 늦춘다. */
public final class SchedulerEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        environment
                .getPropertySources()
                .addLast(new MapPropertySource(
                        "modutaSchedulerDefaults", Map.of("spring.task.scheduling.pool.size", "3")));
    }

    /** application.yaml을 읽은 뒤에 돈다. */
    @Override
    public int getOrder() {
        return ConfigDataEnvironmentPostProcessor.ORDER + 10;
    }
}
