package com.moduta.integration.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

@Configuration(proxyBeanMethods = false)
@ImportHttpServices(group = "station", types = com.moduta.integration.infra.StationAssetGateway.class)
class AssetGatewayConfiguration {}
