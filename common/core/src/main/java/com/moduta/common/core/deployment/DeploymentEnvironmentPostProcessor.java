package com.moduta.common.core.deployment;

import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/** 모든 모듈에 같은 기본 설정을 넣는다. 가장 낮은 순위라 모듈이나 배포 설정이 바꿀 수 있다. */
public final class DeploymentEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        ModutaProperties properties = Deployment.bind(environment);
        if (properties == null) {
            return;
        }
        DeploymentNames names = DeploymentNames.from(properties);

        Map<String, Object> defaults = new HashMap<>();
        defaults.put("spring.application.name", names.serviceName());
        defaults.put("management.endpoints.web.exposure.include", "health,prometheus");
        defaults.put("management.endpoint.health.probes.enabled", "true");
        ModutaProperties.Local local = properties.local();
        defaults.put(
                "server.port",
                local == null ? properties.servicePort() : ServiceAddresses.localPort(local.ports(), names.address()));
        environment.getPropertySources().addLast(new MapPropertySource("modutaDeploymentDefaults", defaults));
    }

    /** application.yaml을 읽은 뒤에 돈다. */
    @Override
    public int getOrder() {
        return ConfigDataEnvironmentPostProcessor.ORDER + 10;
    }
}
