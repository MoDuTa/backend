package com.moduta.common.web.testing;

import com.moduta.common.core.deployment.Deployment;
import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.deployment.ModutaProperties;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.core.testing.TestNumbers;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.stream.Stream;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/** 시험에서만 통하는 내부 토큰을 넣는다. 배포 단위마다 다른 값이라 부른 쪽을 잘못 적으면 시험에서도 401이 난다. */
public final class TestInternalTokens implements EnvironmentPostProcessor, Ordered {

    static String tokenOf(DeploymentNames names) {
        return "test-" + names.address();
    }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        ModutaProperties properties = Deployment.bind(environment);
        if (properties == null) {
            return;
        }
        Map<String, Object> defaults = new HashMap<>();
        defaults.put("moduta.internal.token", tokenOf(DeploymentNames.from(properties)));
        for (ServiceModule module : ServiceModule.values()) {
            deployments(module)
                    .forEach(names -> defaults.put(
                            "moduta.internal.token-hashes[" + names.address() + "]", sha256(tokenOf(names))));
        }
        environment.getPropertySources().addLast(new MapPropertySource("modutaTestInternalTokens", defaults));
    }

    @Override
    public int getOrder() {
        return ConfigDataEnvironmentPostProcessor.ORDER + 10;
    }

    private static Stream<DeploymentNames> deployments(ServiceModule module) {
        return module.isRegional()
                ? Stream.of(module.region(TestNumbers.SEOUL), module.region(TestNumbers.DAEJEON))
                : Stream.of(module.central());
    }

    private static String sha256(String token) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
