package com.moduta.common.web;

import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/** 코드에서 만든 API 문서는 로컬에서만 연다(local/local.yaml). 계약의 원본은 docs의 API 명세서다. */
public final class WebEnvironmentPostProcessor implements EnvironmentPostProcessor {

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        environment
                .getPropertySources()
                .addLast(new MapPropertySource(
                        "modutaWebDefaults",
                        Map.of("springdoc.api-docs.enabled", "false", "springdoc.swagger-ui.enabled", "false")));
    }
}
