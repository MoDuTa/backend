package com.moduta.account.config;

import com.moduta.account.infra.client.*;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

/** F-ACC-09 시민 회원 탈퇴. 공통 설정으로 각 호출을 3초로 제한한다. */
@Configuration
@ImportHttpServices(group = "rental-central", types = RentalWithdrawalClient.class)
@ImportHttpServices(group = "billing", types = BillingWithdrawalClient.class)
class WithdrawalClientConfiguration {}
