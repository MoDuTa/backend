package com.moduta.common.core.deployment;

import com.moduta.common.core.error.CommonErrorCodes;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.core.service.ServiceModule;
import java.time.Clock;
import java.time.ZoneId;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
@ConditionalOnProperty("moduta.service-name")
@EnableConfigurationProperties(ModutaProperties.class)
public class DeploymentAutoConfiguration {

    @Bean
    DeploymentNames deploymentNames(ModutaProperties properties) {
        return DeploymentNames.from(properties);
    }

    @Bean
    ServiceAddresses serviceAddresses(ModutaProperties properties) {
        ModutaProperties.Local local = properties.local();
        return local == null
                ? ServiceAddresses.cluster(properties.servicePort())
                : ServiceAddresses.local(local.ports());
    }

    /** pod의 시계. DB에 저장한 기한은 common:persistence의 {@code DatabaseTime}으로 판정한다. 시험은 움직일 수 있는 시계로 바꾼다. */
    @Bean
    @ConditionalOnMissingBean
    Clock clock() {
        return Clock.system(ZoneId.of("Asia/Seoul"));
    }

    @Bean
    ServiceModule serviceModule(DeploymentNames names) {
        return ServiceModule.of(names);
    }

    @Bean
    BusinessNumbers businessNumbers(Clock clock) {
        return new BusinessNumbers(clock);
    }

    /** API 명세서의 공통 오류 코드가 기본 이름과 다른 서비스는 자기 빈으로 바꾼다. */
    @Bean
    @ConditionalOnMissingBean
    CommonErrorCodes commonErrorCodes(ServiceModule module) {
        return CommonErrorCodes.of(module);
    }
}
