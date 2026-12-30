package com.moduta.rental.regional.config;

import com.moduta.rental.regional.infra.client.central.CentralHandoverClient;
import com.moduta.rental.regional.infra.client.central.CentralVerificationClient;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

/** 철거 전 운영 작업이 부르는 중앙 rental의 API. 제한 시간은 {@code moduta.client.groups}에 있다. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(HandoverProperties.class)
@ImportHttpServices(group = "rental-central", types = CentralHandoverClient.class)
@ImportHttpServices(group = "rental-central--verification", types = CentralVerificationClient.class)
public class HandoverConfig {}
