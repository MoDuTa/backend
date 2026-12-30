package com.moduta.rental.central.config;

import com.moduta.rental.central.infra.client.rental.RegionalRentalClient;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

/** 막고 있는 대여의 이벤트를 다시 보내 줄 지역 rental */
@Configuration(proxyBeanMethods = false)
@ImportHttpServices(group = "rental-regional", types = RegionalRentalClient.class)
public class ClientConfig {}
