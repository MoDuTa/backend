package com.moduta.station.config;

import static com.moduta.station.infra.event.consume.TenantChangeHandler.NAME_TOPIC;
import static com.moduta.station.infra.event.consume.TenantChangeHandler.STATUS_TOPIC;

import com.moduta.common.core.deployment.DeploymentNames;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.TopicPartition;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingClass;
import org.springframework.boot.kafka.autoconfigure.ConcurrentKafkaListenerContainerFactoryConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;

/** F-STN-12 공통 재시도 모듈이 없는 배포에서만 두 Tenant 통지의 원문과 예외 헤더를 보관한다. */
@Configuration(proxyBeanMethods = false)
@Profile("!test")
@ConditionalOnMissingClass("com.moduta.common.event.topic.TopicAutoConfiguration")
class TenantEventConfiguration {
    @Bean
    KafkaAdmin.NewTopics tenantFailureTopics(DeploymentNames names) {
        return new KafkaAdmin.NewTopics(failureTopic(STATUS_TOPIC, names), failureTopic(NAME_TOPIC, names));
    }

    @Bean
    ConcurrentKafkaListenerContainerFactory<Object, Object> kafkaListenerContainerFactory(
            ConcurrentKafkaListenerContainerFactoryConfigurer configurer,
            ConsumerFactory<Object, Object> consumers,
            KafkaOperations<?, ?> producer,
            DeploymentNames names) {
        var factory = new ConcurrentKafkaListenerContainerFactory<Object, Object>();
        configurer.configure(factory, consumers);
        factory.setBatchListener(false);
        var properties = factory.getContainerProperties();
        properties.setAckMode(ContainerProperties.AckMode.RECORD);
        properties.getKafkaConsumerProperties().setProperty(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        factory.setCommonErrorHandler(errorHandler(producer, names));
        return factory;
    }

    static DefaultErrorHandler errorHandler(KafkaOperations<?, ?> producer, DeploymentNames names) {
        var recoverer = new DeadLetterPublishingRecoverer(
                producer,
                (record, error) -> new TopicPartition(failureTopicName(record.topic(), names), record.partition()));
        // 보관에 실패하면 원래 레코드를 다시 읽도록 오류 처리기에 실패를 전파한다.
        recoverer.setFailIfSendResultIsError(true);
        return new DefaultErrorHandler(recoverer);
    }

    private static NewTopic failureTopic(String topic, DeploymentNames names) {
        return TopicBuilder.name(failureTopicName(topic, names)).partitions(3).build();
    }

    private static String failureTopicName(String topic, DeploymentNames names) {
        return topic + "-" + names.consumerGroup() + "-dlt";
    }
}
