package com.moduta.common.web;

import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/** 요청을 받는 모든 서비스에 같은 기본 설정을 넣는다. */
public final class WebEnvironmentPostProcessor implements EnvironmentPostProcessor {

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        Map<String, Object> defaults = Map.of(
                // 코드에서 만든 API 문서는 로컬에서만 연다(local/local.yaml). 계약의 원본은 docs의 API 명세서다
                "springdoc.api-docs.enabled",
                "false",
                "springdoc.swagger-ui.enabled",
                "false",
                // 부르는 쪽(JDK HttpClient)은 쉬는 연결을 30초 들고 있다. 받는 쪽이 먼저 끊으면 그 연결로 보낸 요청이 실패한다
                "server.tomcat.keep-alive-timeout",
                "75s");
        environment.getPropertySources().addLast(new MapPropertySource("modutaWebDefaults", defaults));
    }
}
