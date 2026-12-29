package com.moduta.prediction.config;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.prediction.domain.copy.CopySyncSchedule;
import com.moduta.prediction.infra.client.station.StationClient;
import com.moduta.prediction.infra.client.tenant.TenantClient;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

/** 사본의 원본 서비스와 대조 시각. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CopySyncProperties.class)
@ImportHttpServices(group = "station", types = StationClient.class)
@ImportHttpServices(group = "tenant", types = TenantClient.class)
public class CopyConfig {

    @Bean
    CopySyncSchedule copySyncSchedule(CopySyncProperties properties, DeploymentNames names) {
        return new CopySyncSchedule(
                properties.startTime(), names.tenantId().orElseThrow().value());
    }
}
