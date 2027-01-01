package com.moduta.billing.config;

import com.moduta.billing.infra.client.account.AccountClient;
import com.moduta.billing.infra.client.payment.PaymentClient;
import com.moduta.billing.infra.client.policy.PolicyClient;
import com.moduta.billing.infra.client.tenant.TenantClient;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

/** 사본의 원본 서비스와 결제를 만드는 payment */
@Configuration(proxyBeanMethods = false)
@ImportHttpServices(group = "account", types = AccountClient.class)
@ImportHttpServices(group = "payment", types = PaymentClient.class)
@ImportHttpServices(group = "policy", types = PolicyClient.class)
@ImportHttpServices(group = "tenant", types = TenantClient.class)
public class ClientConfig {}
