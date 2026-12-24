package com.moduta.account.config;

import static com.moduta.account.domain.AccountError.*;

@org.springframework.context.annotation.Configuration
@org.springframework.web.service.registry.ImportHttpServices(
        group = "policy",
        types = com.moduta.account.infra.client.PolicyClient.class)
class PolicyClientConfiguration {}
