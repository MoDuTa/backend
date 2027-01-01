package com.moduta.common.core.log;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Configuration;

@ExtendWith(OutputCaptureExtension.class)
class LogContextTest {

    @Configuration(proxyBeanMethods = false)
    static class App {}

    @AfterEach
    void clear() {
        MDC.clear();
    }

    private static List<String> keys() {
        return Arrays.stream(LogContext.class.getFields())
                .filter(field -> Modifier.isStatic(field.getModifiers()))
                .map(LogContextTest::value)
                .toList();
    }

    private static String value(Field field) {
        try {
            return (String) field.get(null);
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    @DisplayName("설계 7.9 모든 값을 채워도 ecs 로그 한 줄이 나온다. 형식이 쓰는 이름과 겹치면 그 줄이 사라진다")
    void printsEveryKey(CapturedOutput output) {
        assertThat(keys()).hasSizeGreaterThan(5);
        try (var app = new SpringApplicationBuilder(App.class)
                .web(WebApplicationType.NONE)
                .run(
                        "--moduta.service-name=station",
                        "--moduta.scope=REGION",
                        "--moduta.tenant-id=001",
                        "--logging.structured.format.console=ecs")) {
            keys().forEach(key -> LogContext.put(key, "value-" + key));
            MDC.put("traceId", "value-traceId");
            MDC.put("spanId", "value-spanId");

            LoggerFactory.getLogger(LogContextTest.class).info("한 줄");
        }

        String line = output.getOut()
                .lines()
                .filter(each -> each.contains("한 줄"))
                .findFirst()
                .orElseThrow();
        assertThat(line).contains("\"service\":{\"name\":\"station\"", "value-traceId", "value-spanId");
        assertThat(keys()).allSatisfy(key -> assertThat(line).contains("\"%s\":\"value-%s\"".formatted(key, key)));
    }

    @Test
    @DisplayName("설계 7.9 요청이 끝나면 넣은 값을 모두 지운다")
    void clearsEveryKey() {
        keys().forEach(key -> LogContext.put(key, "value"));

        LogContext.clear();

        assertThat(MDC.getCopyOfContextMap()).isNullOrEmpty();
    }
}
