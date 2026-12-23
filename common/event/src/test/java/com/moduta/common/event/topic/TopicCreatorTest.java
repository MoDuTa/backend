package com.moduta.common.event.topic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.testsupport.WithKafka;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.apache.kafka.clients.admin.NewTopic;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaAdminOperations;

@IntegrationTest
@WithKafka
@SpringBootTest(
        classes = TopicCreatorTest.NoListeners.class,
        properties = {"moduta.service-name=billing", "moduta.scope=CENTRAL"})
class TopicCreatorTest {

    /** 시험끼리 Kafka 하나를 함께 쓴다. 받는 처리기를 두면 그 재시도 토픽까지 만들어 다른 시험에 남는다. */
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    static class NoListeners {}

    private static final String FEW = "test.few";
    private static final String MANY = "test.many";
    private static final String MISSING = "test.missing";

    @Autowired
    KafkaAdminOperations admin;

    @Autowired
    TopicProperties properties;

    @Test
    @DisplayName("설계 4.12 없는 토픽만 만들고, 이미 있는 토픽은 파티션 수가 설정과 달라도 바꾸지 않는다")
    void leavesExistingTopicsAlone() {
        admin.createOrModifyTopics(new NewTopic(FEW, 1, (short) 1), new NewTopic(MANY, 6, (short) 1));
        waitFor(Map.of(FEW, 1, MANY, 6));

        TopicCreator creator = new TopicCreator(
                admin, new KafkaListenerEndpointRegistry(), List.of(FEW, MANY, MISSING), "billing-central", properties);
        creator.start();
        try {
            waitFor(Map.of(FEW, 1, MANY, 6, MISSING, 3));
        } finally {
            creator.stop();
        }
    }

    /** 만들거나 늘린 것이 브로커에 퍼지기까지 조금 걸린다. */
    private void waitFor(Map<String, Integer> partitions) {
        await().atMost(Duration.ofSeconds(20))
                .ignoreExceptionsInstanceOf(KafkaException.class)
                .untilAsserted(() -> assertThat(
                                admin.describeTopics(partitions.keySet().toArray(String[]::new)).values().stream()
                                        .collect(Collectors.toMap(
                                                topic -> topic.name(),
                                                topic -> topic.partitions().size())))
                        .isEqualTo(partitions));
    }
}
