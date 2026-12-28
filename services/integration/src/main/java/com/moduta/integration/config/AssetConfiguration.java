package com.moduta.integration.config;

import com.moduta.integration.application.AssetPermission;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

@Configuration(proxyBeanMethods = false)
@ImportHttpServices(group = "tenant", types = AssetPermission.Tenant.class)
class AssetConfiguration {}
