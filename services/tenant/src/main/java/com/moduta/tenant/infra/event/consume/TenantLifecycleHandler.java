package com.moduta.tenant.infra.event.consume;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.event.*;
import com.moduta.common.event.consume.*;
import com.moduta.common.event.topic.ConsumerTopicNames;
import com.moduta.tenant.application.tenant.*;
import java.time.*;
import java.time.format.DateTimeParseException;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.*;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** F-TNT-11 준비 전환, F-TNT-12 정리 확인, F-TNT-17 배포 결과 반영, F-TNT-20 지역 대여 사본 저장 확인 */
@Component
@RequiredArgsConstructor
public class TenantLifecycleHandler {
    private final EventProcessor events;
    private final PrepareTenant prepare;
    private final RecordDeployment deployment;
    private final RecordTeardownResult teardown;
    private final RetryDeployment retryDeployment;

    private final ConfirmStatusDelivery confirmation;
    private final DeploymentNames names;

    @KafkaListener(topics = "central.infra.deployment-result")
    public void deploy(
            @Payload EventEnvelope event,
            @Header(value = KafkaHeaders.RECEIVED_KEY, required = false) @Nullable String key) {
        if (key == null || !matches(event, key)) return;
        events.process(event, new EventType<>("EV-INF-01", 1, JsonNode.class), p -> {
            String result = text(p, "result");
            String job = text(p, "jobId");
            String failure = text(p, "failureReason");
            if (job == null
                    || job.isBlank()
                    || result == null
                    || !("FAILED".equals(result) || "COMPLETED".equals(result))
                    || ("FAILED".equals(result)
                            ? failure == null || failure.isBlank()
                            : !p.path("failureReason").isNull()))
                throw new UnreadableEventException("EV-INF-01 배포 결과 오류");
            String type = text(p, "jobType");
            if ("DEPLOY".equals(type)) {
                deployment.execute(key, job, result, failure, at(p, "checkedAt"));
            } else if ("TEARDOWN".equals(type) && job.matches("[a-zA-Z0-9_-]{1,40}")) {
                teardown.execute(
                        key,
                        job,
                        result,
                        failure,
                        DeploymentCancellationHandler.checkedAt(p).toInstant());
            } else throw new UnreadableEventException("EV-INF-01 작업 종류 또는 번호 오류");
        });
    }

    @KafkaListener(topics = "central.infra.deployment-recovered")
    public void recovered(
            @Payload EventEnvelope event,
            @Header(value = KafkaHeaders.RECEIVED_KEY, required = false) @Nullable String key) {
        if (key == null || !matches(event, key)) return;
        events.process(event, new EventType<>("EV-INF-02", 1, JsonNode.class), p -> {
            String job = text(p, "jobId");
            if (job == null || job.isBlank() || job.length() > 40)
                throw new UnreadableEventException("장애 해소 통지의 작업 번호 오류");
            if (p.has("jobType") && !"DEPLOY".equals(text(p, "jobType"))) return;
            retryDeployment.execute(key, job, at(p, "recoveredAt"));
        });
    }

    @KafkaListener(topics = "central.account.tenant-master-password-changed")
    public void password(
            @Payload EventEnvelope event,
            @Header(value = KafkaHeaders.RECEIVED_KEY, required = false) @Nullable String key) {
        if (key == null || !matches(event, key)) return;
        events.process(
                event,
                new EventType<>("EV-ACC-07", 1, JsonNode.class),
                p -> prepare.execute(key, event.eventId(), at(p, "changedAt")));
    }

    @KafkaListener(topics = "#{@regionTopics.of('rental','tenant-status-saved')}")
    public void saved(
            @Payload EventEnvelope event,
            @Header(KafkaHeaders.RECEIVED_TOPIC) String topic,
            @Header(value = KafkaHeaders.RECEIVED_KEY, required = false) @Nullable String key) {
        if (key == null || !key.matches("(?!000)[0-9]{3}") || !key.equals(event.tenantId())) return;
        String source = key + ".rental.tenant-status-saved";
        String retry = source + ConsumerTopicNames.retrySuffix(names.consumerGroup());
        if (!topic.equals(source)
                && !topic.equals(retry)
                && !(topic.startsWith(retry + "-")
                        && topic.substring(retry.length() + 1).matches("[0-9]+"))) return;
        events.process(event, new EventType<>("EV-RNT-13", 1, JsonNode.class), p -> {
            var number = p.path("savedChangeNo");
            if (!number.isIntegralNumber()
                    || !number.canConvertToLong()
                    || number.asLong() < 1
                    || number.asLong() > 9_007_199_254_740_991L)
                throw new UnreadableEventException("EV-RNT-13 변경 번호 오류");
            at(p, "savedAt");
            confirmation.execute(key, number.asLong());
        });
    }

    private static boolean matches(EventEnvelope event, @Nullable String key) {
        return key != null
                && key.matches("(?!000)[0-9]{3}")
                && key.equals(event.tenantId())
                && key.equals(text(event.payload(), "tenantId"));
    }

    private static @Nullable String text(JsonNode p, String name) {
        return p.path(name).isString() ? p.path(name).asString() : null;
    }

    private static Instant at(JsonNode p, String name) {
        try {
            return Instant.parse(p.path(name).asString(""));
        } catch (DateTimeParseException e) {
            throw new UnreadableEventException("이벤트 시각 오류 " + name);
        }
    }
}
