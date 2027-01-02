package com.moduta.common.event.consume;

import com.moduta.common.core.deployment.DeploymentAutoConfiguration;
import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.cleanup.ExpiredRows;
import io.micrometer.observation.ObservationRegistry;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcClientAutoConfiguration;
import org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

@AutoConfiguration(
        after = {
            DeploymentAutoConfiguration.class,
            HibernateJpaAutoConfiguration.class,
            JacksonAutoConfiguration.class,
            JdbcClientAutoConfiguration.class
        },
        before = KafkaAutoConfiguration.class)
@ConditionalOnBean({DeploymentNames.class, PlatformTransactionManager.class})
@EnableConfigurationProperties(ProcessedEventProperties.class)
public class EventAutoConfiguration {

    @Bean
    EventEnvelopeConverter eventEnvelopeConverter(JsonMapper json, ObjectProvider<ObservationRegistry> observations) {
        return new EventEnvelopeConverter(exact(json), observations.getIfAvailable(() -> ObservationRegistry.NOOP));
    }

    @Bean
    EventProcessor eventProcessor(
            ObjectProvider<ProcessedEventStore> store,
            PlatformTransactionManager transactionManager,
            DeploymentNames names,
            BusinessNumbers numbers,
            Clock clock,
            JsonMapper json) {
        return new EventProcessor(
                store.getIfAvailable(),
                new TransactionTemplate(transactionManager),
                names,
                numbers,
                clock,
                exact(json));
    }

    @Bean
    @ConditionalOnProperty("moduta.processed-event.enabled")
    ProcessedEventStore processedEventStore(JdbcClient jdbc) {
        return new ProcessedEventStore(jdbc);
    }

    @Bean
    @ConditionalOnProperty("moduta.processed-event.enabled")
    ExpiredRows expiredProcessedEvents(ProcessedEventStore store, ProcessedEventProperties properties, Clock clock) {
        return new ExpiredRows(
                "processed_event",
                limit -> store.deleteProcessedBefore(clock.instant().minus(properties.retention()), limit));
    }

    /** 위도·경도와 비율 같은 소수를 받은 그대로 읽는다. 정수 자리에 소수가 오면 버림하지 않고 형식 오류로 본다. 이벤트에는 필드가 더해질 수 있어, 서비스 설정과 무관하게 모르는 필드를 무시한다(공통 API·DB 규격 4.3). */
    private static JsonMapper exact(JsonMapper json) {
        return json.rebuild()
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build();
    }
}
