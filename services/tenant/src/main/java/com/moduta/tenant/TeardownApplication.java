package com.moduta.tenant;

import com.moduta.tenant.application.tenant.ApproveTeardown;
import com.moduta.tenant.application.tenant.VerifyTeardownObservation;
import com.moduta.tenant.domain.tenant.GatewayEvidence.Observation;
import java.io.IOException;
import java.nio.file.*;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.*;
import org.springframework.boot.builder.SpringApplicationBuilder;
import tools.jackson.databind.*;
import tools.jackson.databind.json.JsonMapper;

/** F-TNT-12 정리 확인. 일반 서비스에 등록하지 않는 일회성 작업이다. 독립 관측 자료가 없으면 실행하지 않는다. */
@RequiredArgsConstructor
public class TeardownApplication implements ApplicationRunner {
    private final VerifyTeardownObservation observations;
    private final ApproveTeardown approve;

    @Value("${moduta.tenant.teardown-observation:}")
    private String observationFile;

    public static void main(String[] args) {
        validate(args);
        var off = Stream.of(
                "--moduta.scheduler.enabled=false",
                "--moduta.kafka.auto-startup=false",
                "--spring.kafka.listener.auto-startup=false");
        new SpringApplicationBuilder(TenantApplication.class, TeardownApplication.class)
                .web(WebApplicationType.NONE)
                .lazyInitialization(true)
                .run(Stream.concat(Stream.of(args), off).toArray(String[]::new))
                .close();
    }

    private static void validate(String[] args) {
        if (args.length < 3
                || !args[1].matches("(?!000)[0-9]{3}")
                || args[2].isBlank()
                || args[2].startsWith("--")
                || !((args.length == 3 && "OBSERVE".equals(args[0]))
                        || (args.length == 4
                                && "REAPPROVE".equals(args[0])
                                && args[3].matches("[a-zA-Z0-9_-]{1,40}")
                                && !args[3].startsWith("--"))))
            throw new IllegalArgumentException("철거 관측 또는 재승인 대상 오류");
    }

    @Override
    public void run(ApplicationArguments arguments) {
        var args = arguments.getNonOptionArgs().toArray(String[]::new);
        validate(args);
        if (observationFile.isBlank()) throw new IllegalStateException("독립 관측 자료 미설정");
        Observation observed;
        try (var input = Files.newInputStream(Path.of(observationFile))) {
            observed = JsonMapper.builder()
                    .enable(
                            DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                            DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,
                            DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES,
                            DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
                    .build()
                    .readValue(input, Observation.class);
        } catch (IOException | tools.jackson.core.JacksonException ex) {
            throw new IllegalArgumentException("철거 독립 관측 자료 형식 오류");
        }
        if (!args[1].equals(observed.key().tenantId())
                || !args[2].equals(observed.key().evidenceId())) throw new IllegalArgumentException("철거 독립 관측 대상 불일치");
        if ("OBSERVE".equals(args[0])) {
            observations.execute(observed);
        } else if (approve.execute(observed, args[3]).isEmpty()) {
            throw new IllegalStateException("철거 재승인 보류");
        }
    }
}
