package com.moduta.common.event;

import com.moduta.common.core.deployment.Deployment;
import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.deployment.ModutaProperties;
import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/** Kafka의 공통 기본값(디렉터리 설계 4.12) */
public final class EventEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        ModutaProperties properties = Deployment.bind(environment);
        if (properties == null) {
            return;
        }
        Map<String, Object> defaults = new HashMap<>();
        defaults.put(
                "spring.kafka.consumer.group-id",
                DeploymentNames.from(properties).consumerGroup());
        // 새로 뜬 서비스가 아직 받은 적 없는 토픽은 처음부터 받는다. 기본값이면 그 전에 온 이벤트를 놓친다
        defaults.put("spring.kafka.consumer.auto-offset-reset", "earliest");
        // 보내는 서비스보다 먼저 떴을 때 새 토픽을 빨리 알아챈다. 기본값은 5분이다
        defaults.put("spring.kafka.consumer.properties.metadata.max.age.ms", "30000");
        defaults.put("spring.kafka.consumer.properties.allow.auto.create.topics", "false");
        // 처리 트랜잭션이 커밋된 이벤트마다 위치를 남긴다
        defaults.put("spring.kafka.listener.ack-mode", "record");
        defaults.put("spring.kafka.producer.acks", "all");
        // 아웃박스는 줄을 잠근 채 보내므로 오래 기다리지 않는다. 실패하면 간격을 두고 다시 보낸다
        defaults.put("spring.kafka.producer.properties.max.block.ms", "3000");
        defaults.put("spring.kafka.producer.properties.request.timeout.ms", "3000");
        defaults.put("spring.kafka.producer.properties.delivery.timeout.ms", "5000");
        defaults.put("spring.kafka.admin.operation-timeout", "10s");
        // HTTP와 Kafka의 추적을 변수 하나로 함께 켜고 끈다(디렉터리 설계 7.9)
        defaults.put("spring.kafka.template.observation-enabled", "${management.tracing.export.enabled:false}");
        defaults.put("spring.kafka.listener.observation-enabled", "${management.tracing.export.enabled:false}");
        environment.getPropertySources().addLast(new MapPropertySource("modutaEventDefaults", defaults));
    }

    /** application.yaml을 읽은 뒤에 돈다. */
    @Override
    public int getOrder() {
        return ConfigDataEnvironmentPostProcessor.ORDER + 10;
    }
}
