package com.moduta.common.testsupport;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.kafka.KafkaContainer;

/** JVM 하나에 하나만 띄우는 Kafka. {@link WithKafka}를 붙인 시험만 쓴다. */
@TestConfiguration(proxyBeanMethods = false)
class KafkaTestContainer {

    /** {@code @ImportTestcontainers}는 시험 하나에 하나만 읽으므로 PostgreSQL이 이미 쓰고 있어 빈으로 넣는다. */
    @Bean
    DynamicPropertyRegistrar kafkaProperties() {
        return registry -> {
            registry.add("spring.kafka.bootstrap-servers", () -> Holder.KAFKA.getBootstrapServers());
            registry.add("spring.kafka.listener.auto-startup", () -> "true");
            registry.add("moduta.kafka.auto-startup", () -> "true");
        };
    }

    private static final class Holder {

        static final KafkaContainer KAFKA = start();

        private static KafkaContainer start() {
            // 배포처럼 없는 토픽을 브로커가 저절로 만들지 않게 한다
            KafkaContainer kafka =
                    new KafkaContainer(TestImages.get("kafka")).withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false");
            kafka.start();
            return kafka;
        }
    }
}
