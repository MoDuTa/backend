package com.moduta.account.config;

import com.moduta.account.infra.client.DriverLockClient;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

/** F-ACC-17·25 배송기사 계정 중지와 결과 재확인. */
@Configuration
@ImportHttpServices(group = "field-ops", types = DriverLockClient.class)
class FieldOpsClientConfiguration {}
