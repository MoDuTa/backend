package com.moduta.billing.config;

import com.moduta.billing.infra.client.policy.PolicyClient;
import com.moduta.billing.infra.client.tenant.TenantClient;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

/** 사본의 원본 서비스 */
@Configuration(proxyBeanMethods = false)
@ImportHttpServices(group = "policy", types = PolicyClient.class)
@ImportHttpServices(group = "tenant", types = TenantClient.class)
public class ClientConfig {}
