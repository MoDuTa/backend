package com.moduta.common.event.replay;

import com.moduta.common.core.deployment.DeploymentAutoConfiguration;
import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.event.ToolArguments;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.LoggingProducerListener;
import org.springframework.kafka.support.ProducerListener;

/**
 * 실패 토픽의 이벤트를 원래 토픽으로 다시 보내고 끝나는 실행 모드. 원인을 고친 뒤 서비스와 같은 이미지로 한 번 돌린다(디렉터리 설계 4.12).
 *
 * <pre>{@code
 * java -cp "BOOT-INF/classes:BOOT-INF/lib/*" com.moduta.common.event.replay.DeadLetterReplayApplication \
 *     --topic=central.payment.payment-completed
 * }</pre>
 *
 * <p>받는 값: {@code SPRING_KAFKA_BOOTSTRAP_SERVERS}, 지역 서비스는 {@code MODUTA_TENANT_ID}. DB에는 붙지 않는다.
 */
@SpringBootConfiguration(proxyBeanMethods = false)
@ImportAutoConfiguration({DeploymentAutoConfiguration.class, KafkaAutoConfiguration.class})
public class DeadLetterReplayApplication {

    private static final Logger log = LoggerFactory.getLogger(DeadLetterReplayApplication.class);

    public static void main(String[] args) {
        new SpringApplicationBuilder(DeadLetterReplayApplication.class)
                .web(WebApplicationType.NONE)
                .run(args)
                .close();
    }

    /** 이벤트 내용에는 개인정보가 있을 수 있어 보내기 실패 로그에 넣지 않는다. */
    @Bean
    ProducerListener<Object, Object> failedSendListener() {
        LoggingProducerListener<Object, Object> listener = new LoggingProducerListener<>();
        listener.setIncludeContents(false);
        return listener;
    }

    @Bean
    ApplicationRunner replayDeadLetters(
            ConsumerFactory<String, String> consumers, KafkaTemplate<String, String> kafka, DeploymentNames names) {
        return arguments -> {
            ToolArguments.check(arguments, "--topic=.+");
            List<String> topics = arguments.getOptionValues("topic");
            if (topics == null) {
                throw new IllegalArgumentException("--topic=원래 토픽의 전체 이름이 필요합니다");
            }
            DeadLetterReplayer replayer = new DeadLetterReplayer(consumers, kafka, names.consumerGroup());
            for (String topic : topics) {
                log.info("실패 토픽의 이벤트를 다시 보냈습니다: {} {}건", topic, replayer.replay(topic));
            }
        };
    }
}
