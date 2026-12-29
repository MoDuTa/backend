package com.moduta.integration.config;

import com.moduta.integration.infra.RightsClients;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

@Configuration(proxyBeanMethods = false)
@ImportHttpServices(group = "billing", types = RightsClients.Billing.class)
@ImportHttpServices(group = "mileage", types = RightsClients.Mileage.class)
@ImportHttpServices(group = "rental-regional", types = RightsClients.Rental.class)
class RightsConfiguration {}
