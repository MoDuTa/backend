package com.moduta.rental.regional.config;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.rental.regional.domain.copy.ReconcileSchedule;
import com.moduta.rental.regional.infra.client.bike.BikeClient;
import com.moduta.rental.regional.infra.client.policy.PolicyClient;
import com.moduta.rental.regional.infra.client.station.StationClient;
import com.moduta.rental.regional.infra.client.tenant.TenantClient;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

/** 사본의 원본 서비스와 대조 시각. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CopyReconcileProperties.class)
@ImportHttpServices(group = "bike", types = BikeClient.class)
@ImportHttpServices(group = "station", types = StationClient.class)
@ImportHttpServices(group = "policy", types = PolicyClient.class)
@ImportHttpServices(group = "tenant", types = TenantClient.class)
public class CopyConfig {

    @Bean
    ReconcileSchedule reconcileSchedule(CopyReconcileProperties properties, DeploymentNames names) {
        return new ReconcileSchedule(
                properties.startTime(), names.tenantId().orElseThrow().value());
    }
}
