package com.moduta.common.core.deployment;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
@ConditionalOnProperty("moduta.service-name")
@EnableConfigurationProperties(ModutaProperties.class)
public class DeploymentAutoConfiguration {

    @Bean
    DeploymentNames deploymentNames(ModutaProperties properties) {
        return DeploymentNames.from(properties);
    }

    @Bean
    ServiceAddresses serviceAddresses(ModutaProperties properties) {
        ModutaProperties.Local local = properties.local();
        return local == null
                ? ServiceAddresses.cluster(properties.servicePort())
                : ServiceAddresses.local(local.ports());
    }

    /** 판정 시각은 모두 이 시계에서 받는다. 시험은 움직일 수 있는 시계로 바꾼다. */
    @Bean
    @ConditionalOnMissingBean
    Clock clock() {
        return Clock.system(ZoneId.of("Asia/Seoul"));
    }
}
