package com.moduta.account.config;

import com.moduta.account.infra.client.TenantStatusClient;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

@Configuration
@ImportHttpServices(group = "tenant", types = TenantStatusClient.class)
class TenantStatusClientConfiguration {}
