package com.moduta.integration.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

@Configuration(proxyBeanMethods = false)
@ImportHttpServices(group = "account", types = com.moduta.integration.infra.MigrationAccountClient.class)
class MigrationAccountConfiguration {}
