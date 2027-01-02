package com.moduta.settlement.config;

import com.moduta.settlement.infra.client.payment.PaymentClient;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

/** 정산이 부르는 상대 서비스 */
@Configuration(proxyBeanMethods = false)
@ImportHttpServices(group = "payment", types = PaymentClient.class)
class ClientConfig {}
