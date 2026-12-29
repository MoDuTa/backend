package com.moduta.integration.config;

import com.moduta.integration.infra.TenantClient;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

@Configuration(proxyBeanMethods = false)
@ImportHttpServices(group = "tenant", types = TenantClient.class)
@ImportHttpServices(group = "bike", types = com.moduta.integration.infra.BikeImportClient.class)
class AssetConfiguration {}
