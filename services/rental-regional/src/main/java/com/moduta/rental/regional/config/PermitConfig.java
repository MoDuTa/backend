package com.moduta.rental.regional.config;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.rental.regional.domain.permit.SealedRecordOpener;
import com.moduta.rental.regional.domain.permit.ServerSigner;
import com.moduta.rental.regional.domain.permit.SessionKeyCipher;
import com.moduta.rental.regional.infra.client.billing.BillingClient;
import com.moduta.rental.regional.infra.client.central.CentralOccupationClient;
import com.moduta.rental.regional.infra.client.central.CentralRentalClient;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

/** 허가값의 키와 승인 때 부르는 중앙 서비스. 키가 없거나 틀리면 여기서 서비스가 뜨지 않는다. 시민이 승인하다가 실패하는 것보다 먼저 드러난다. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PermitKeyProperties.class)
@ImportHttpServices(group = "rental-central", types = CentralRentalClient.class)
@ImportHttpServices(group = "rental-central--quick", types = CentralOccupationClient.class)
@ImportHttpServices(group = "billing", types = BillingClient.class)
public class PermitConfig {

    @Bean
    ServerSigner serverSigner(PermitKeyProperties keys, DeploymentNames names) {
        return new ServerSigner(
                names.tenantId().orElseThrow().value(),
                keys.signing().keyId(),
                keys.signing().privateKey());
    }

    @Bean
    SealedRecordOpener sealedRecordOpener(PermitKeyProperties keys) {
        return new SealedRecordOpener(keys.sealing().privateKeys());
    }

    @Bean
    SessionKeyCipher sessionKeyCipher(PermitKeyProperties keys) {
        return new SessionKeyCipher(keys.session().encryptionKey());
    }
}
