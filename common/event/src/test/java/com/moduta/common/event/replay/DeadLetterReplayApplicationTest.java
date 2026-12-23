package com.moduta.common.event.replay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.catchThrowable;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.Message;
import org.springframework.messaging.support.MessageBuilder;

@ExtendWith(OutputCaptureExtension.class)
class DeadLetterReplayApplicationTest {

    @ParameterizedTest
    @ValueSource(strings = {"--topic", "--topic=", "--dry-run", "남는 인자"})
    @DisplayName("설계 4.12 재생 도구는 인자를 잘못 적으면 Kafka에 붙기 전에 끝난다")
    void refusesWrongOptions(String wrong) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> DeadLetterReplayApplication.main(new String[] {
                    "--moduta.service-name=billing",
                    "--moduta.scope=CENTRAL",
                    // 아무도 받지 않는 주소
                    "--spring.kafka.bootstrap-servers=localhost:1",
                    "--topic=central.billing.probed",
                    wrong
                }))
                .withMessage("5번째 인자를 알 수 없거나 값이 빠졌습니다");
    }

    @Test
    @DisplayName("설계 7.9 다시 보내지 못해도 로그에 메시지 키와 내용을 남기지 않는다")
    void hidesContentsInLogs(CapturedOutput output) {
        new ApplicationContextRunner()
                .withUserConfiguration(DeadLetterReplayApplication.class)
                .withPropertyValues(
                        "moduta.service-name=billing",
                        "moduta.scope=CENTRAL",
                        // 아무도 받지 않는 주소
                        "spring.kafka.bootstrap-servers=localhost:1",
                        "spring.kafka.producer.properties.max.block.ms=100")
                .run(context -> {
                    Message<String> message = MessageBuilder.withPayload("비밀 내용")
                            .setHeader(KafkaHeaders.TOPIC, "central.billing.probed")
                            .setHeader(KafkaHeaders.KEY, "비밀 키")
                            .build();
                    KafkaTemplate<?, ?> kafka = context.getBean(KafkaTemplate.class);
                    assertThat(catchThrowable(() -> kafka.send(message))).isInstanceOf(KafkaException.class);
                });

        assertThat(output).contains("central.billing.probed").doesNotContain("비밀 키", "비밀 내용");
    }
}
