package com.moduta.common.event.topic;

import com.moduta.common.core.deployment.DeploymentAutoConfiguration;
import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.deployment.ModutaProperties;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.event.RetrySchedule;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.event.outbox.OutboxProperties;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Lazy;
import org.springframework.kafka.annotation.EnableKafkaRetryTopic;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.retrytopic.RetryTopicConfiguration;
import org.springframework.kafka.retrytopic.RetryTopicConfigurationBuilder;
import org.springframework.kafka.retrytopic.RetryTopicSchedulerWrapper;
import org.springframework.kafka.retrytopic.SameIntervalTopicReuseStrategy;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.util.backoff.BackOff;
import org.springframework.util.backoff.BackOffExecution;
import tools.jackson.databind.json.JsonMapper;

/**
 * 재시도 토픽과 토픽 만들기. 모든 {@code @KafkaListener}에 같은 재시도 규칙이 붙는다.
 *
 * <p>토픽마다 재시도 토픽을 만들므로 {@code topicPattern}을 쓰면 서비스가 뜨지 않는다. 지역 토픽은 {@link RegionTopics}로 적는다.
 */
@AutoConfiguration(
        after = {DeploymentAutoConfiguration.class, JacksonAutoConfiguration.class},
        afterName = "org.springframework.boot.micrometer.metrics.autoconfigure.CompositeMeterRegistryAutoConfiguration",
        before = KafkaAutoConfiguration.class)
@ConditionalOnBean(DeploymentNames.class)
@EnableConfigurationProperties({OutboxProperties.class, TopicProperties.class})
@EnableKafkaRetryTopic
public class TopicAutoConfiguration {

    @Bean
    RetryTopicConfiguration eventRetryTopics(
            @Lazy KafkaTemplate<String, String> kafka, DeploymentNames names, TopicProperties properties) {
        return RetryTopicConfigurationBuilder.newInstance()
                .maxAttempts(RetrySchedule.MAX_RETRIES + 1)
                .customBackoff(backOff(properties.retrySchedule()))
                .sameIntervalTopicReuseStrategy(SameIntervalTopicReuseStrategy.SINGLE_TOPIC)
                .retryTopicSuffix(ConsumerTopicNames.retrySuffix(names.consumerGroup()))
                .dltSuffix(ConsumerTopicNames.deadLetterSuffix(names.consumerGroup()))
                .notRetryOn(List.of(UnreadableEventException.class))
                .traversingCauses()
                // 토픽은 TopicCreator가 만든다. 켜면 보내는 쪽의 토픽까지 만들게 된다
                .doNotAutoCreateRetryTopics()
                // 실패 토픽은 사람이 보고 다시 보낸다. 받아 버리면 쌓인 수를 알 수 없다
                .autoStartDltHandler(false)
                .create(kafka);
    }

    @Bean
    RetryTopicSchedulerWrapper eventRetryScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setThreadNamePrefix("event-retry-");
        scheduler.setDaemon(true);
        return new RetryTopicSchedulerWrapper(scheduler);
    }

    @Bean
    FailedEventListener failedEventListener(
            ObjectProvider<MeterRegistry> meters, JsonMapper json, DeploymentNames names) {
        return new FailedEventListener(meters.getIfAvailable(SimpleMeterRegistry::new), json, names.consumerGroup());
    }

    @Bean
    RegionTopics regionTopics(DeploymentNames names, ModutaProperties properties) {
        List<TenantId> tenants = names.tenantId()
                .map(List::of)
                .orElseGet(() -> properties.tenants().stream()
                        .map(TenantId::new)
                        .distinct()
                        .toList());
        return new RegionTopics(tenants);
    }

    @Bean
    TopicCreator topicCreator(
            KafkaAdmin admin,
            KafkaListenerEndpointRegistry listeners,
            OutboxProperties outbox,
            DeploymentNames names,
            TopicProperties properties) {
        // 추적 기록에 적을 Kafka 이름이다. 비워 두면 첫 발행 때 Kafka에 물어, 닿지 않으면 아웃박스가 줄을 잠근 채 1분쯤 멈춘다
        admin.setClusterId("moduta");
        List<String> published = outbox.topics().stream().map(names::topic).toList();
        return new TopicCreator(admin, listeners, published, names.consumerGroup(), properties);
    }

    private static BackOff backOff(RetrySchedule schedule) {
        return () -> new BackOffExecution() {
            private int retry;

            @Override
            public long nextBackOff() {
                return schedule.delay(++retry).toMillis();
            }
        };
    }
}
