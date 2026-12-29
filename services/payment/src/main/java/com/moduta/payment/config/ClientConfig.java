package com.moduta.payment.config;

import com.moduta.payment.infra.client.mileage.MileageClient;
import com.moduta.payment.infra.client.simulator.SimulatorClient;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

/** 승인 요청에서 부르는 서비스 */
@Configuration(proxyBeanMethods = false)
@ImportHttpServices(group = "mileage", types = MileageClient.class)
@ImportHttpServices(group = "simulator", types = SimulatorClient.class)
public class ClientConfig {}
