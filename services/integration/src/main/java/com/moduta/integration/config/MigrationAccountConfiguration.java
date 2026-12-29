package com.moduta.integration.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

/** F-ITG-09 Account 이관 클라이언트 설정 */
@Configuration(proxyBeanMethods = false)
@ImportHttpServices(group = "account", types = com.moduta.integration.infra.MigrationAccountClient.class)
class MigrationAccountConfiguration {}
