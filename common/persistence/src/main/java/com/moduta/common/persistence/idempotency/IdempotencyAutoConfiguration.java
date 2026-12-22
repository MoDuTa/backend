package com.moduta.common.persistence.idempotency;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.moduta.common.core.deployment.DeploymentAutoConfiguration;
import com.moduta.common.core.error.CommonErrorCodes;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcClientAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

@AutoConfiguration(
        after = {
            DeploymentAutoConfiguration.class,
            HibernateJpaAutoConfiguration.class,
            JacksonAutoConfiguration.class,
            JdbcClientAutoConfiguration.class
        })
@ConditionalOnProperty("moduta.idempotency.enabled")
@EnableConfigurationProperties(IdempotencyProperties.class)
public class IdempotencyAutoConfiguration {

    @Bean
    IdempotentExecutor idempotentExecutor(
            JdbcClient jdbc,
            PlatformTransactionManager transactionManager,
            CommonErrorCodes codes,
            Clock clock,
            JsonMapper json,
            IdempotencyProperties properties) {
        // 필드 순서가 바뀌거나 비어 있는 필드가 늘어도 같은 요청으로 본다
        JsonMapper canonicalJson = json.rebuild()
                .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
                .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                .changeDefaultPropertyInclusion(value -> value.withValueInclusion(JsonInclude.Include.NON_NULL))
                .build();
        return new IdempotentExecutor(
                new IdempotencyKeyStore(jdbc),
                new TransactionTemplate(transactionManager),
                codes,
                clock,
                json,
                canonicalJson,
                properties.retention());
    }
}
