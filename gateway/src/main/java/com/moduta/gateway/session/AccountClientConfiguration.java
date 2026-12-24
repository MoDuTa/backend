package com.moduta.gateway.session;

import com.moduta.common.core.deployment.ServiceAddresses;
import com.moduta.common.core.service.ServiceModule;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.support.WebClientAdapter;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;

@Configuration
@EnableScheduling
class AccountClientConfiguration {
    @Bean
    AccountClient accountClient(ServiceAddresses addresses, @Value("${moduta.internal.token:}") String token) {
        var client = WebClient.builder()
                .baseUrl(addresses.baseUrl(ServiceModule.ACCOUNT.central()))
                .defaultHeader("X-Internal-Service", "gateway")
                .defaultHeader("X-Internal-Token", token)
                .build();
        return HttpServiceProxyFactory.builderFor(WebClientAdapter.create(client))
                .build()
                .createClient(AccountClient.class);
    }
}
