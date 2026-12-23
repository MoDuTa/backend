package com.moduta.common.event.outbox;

import com.moduta.common.core.deployment.DeploymentAutoConfiguration;
import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.event.topic.TopicProperties;
import com.moduta.common.persistence.cleanup.ExpiredRows;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcClientAutoConfiguration;
import org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@AutoConfiguration(
        after = {
            DeploymentAutoConfiguration.class,
            HibernateJpaAutoConfiguration.class,
            JacksonAutoConfiguration.class,
            JdbcClientAutoConfiguration.class,
            KafkaAutoConfiguration.class
        },
        afterName = "org.springframework.boot.micrometer.metrics.autoconfigure.CompositeMeterRegistryAutoConfiguration")
@ConditionalOnProperty("moduta.outbox.enabled")
@EnableConfigurationProperties({OutboxProperties.class, TopicProperties.class})
public class OutboxAutoConfiguration {

    @Bean
    OutboxStore outboxStore(JdbcClient jdbc) {
        return new OutboxStore(jdbc);
    }

    @Bean
    Outbox outbox(
            OutboxStore store,
            DeploymentNames names,
            BusinessNumbers numbers,
            Clock clock,
            JsonMapper json,
            OutboxProperties properties) {
        return new Outbox(store, names, numbers, clock, json, properties.topics());
    }

    @Bean
    OutboxRelay outboxRelay(
            OutboxStore store,
            KafkaTemplate<String, String> kafka,
            PlatformTransactionManager transactionManager,
            Clock clock,
            JsonMapper json,
            OutboxProperties properties,
            TopicProperties topics,
            ObjectProvider<MeterRegistry> meters) {
        MeterRegistry registry = meters.getIfAvailable(SimpleMeterRegistry::new);
        Gauge.builder("moduta.outbox.pending", store, target -> target.backlog().count())
                .description("보내기를 기다리는 이벤트 수")
                .register(registry);
        Gauge.builder("moduta.outbox.oldest.pending", store, target -> age(target, clock))
                .description("가장 오래 기다린 이벤트의 대기 시간")
                .baseUnit("seconds")
                .register(registry);
        return new OutboxRelay(
                store, kafka, new TransactionTemplate(transactionManager), clock, json, properties, topics, registry);
    }

    @Bean
    ExpiredRows expiredOutboxEvents(OutboxStore store, OutboxProperties properties, Clock clock) {
        return new ExpiredRows(
                "outbox_event", limit -> store.deleteSentBefore(clock.instant().minus(properties.retention()), limit));
    }

    private static double age(OutboxStore store, Clock clock) {
        Instant oldest = store.backlog().oldest();
        return oldest == null ? 0 : Duration.between(oldest, clock.instant()).toMillis() / 1000.0;
    }
}
