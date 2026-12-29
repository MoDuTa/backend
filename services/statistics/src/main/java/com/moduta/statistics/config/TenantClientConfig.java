package com.moduta.statistics.config;

import com.moduta.statistics.infra.client.tenant.TenantClient;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

/** statistics 서비스 내부 HTTP 클라이언트 등록 설정. */
@Configuration(proxyBeanMethods = false)
@ImportHttpServices(group = "tenant", types = TenantClient.class)
public class TenantClientConfig {}
