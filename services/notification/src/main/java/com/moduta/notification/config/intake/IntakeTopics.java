package com.moduta.notification.config.intake;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.event.topic.ConsumerTopicNames;
import com.moduta.common.event.topic.RegionTopics;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** F-NTF-03 알림 저장 및 전송, F-NTF-04 계정 이벤트에 따른 푸시 등록 정리. 구독 목록과 검증에 같은 토픽을 사용한다. */
@Component
public class IntakeTopics {
    private final Map<String, EventType<JsonNode>> topics = new LinkedHashMap<>();
    private final Pattern retry;
    public static final String SESSION = "central.account.session-ended";
    public static final String WITHDRAWAL = "central.account.withdrawal-confirmed";

    public IntakeTopics(RegionTopics regions, DeploymentNames names) {
        retry = Pattern.compile(Pattern.quote(ConsumerTopicNames.retrySuffix(names.consumerGroup())) + "(?:-[0-9]+)?$");
        add("EV-ACC-08", "central.account.billing-operator-status-changed");
        add("EV-ACC-09", "central.account.alert-requested");
        add("EV-ACC-11", "central.account.account-security-changed");
        add("EV-TNT-04", "central.tenant.alert-requested");
        add("EV-TNT-05", "central.tenant.master-issuable");
        add("EV-BIL-03", "central.billing.alert-requested");
        add("EV-MIL-02", "central.mileage.alert-requested");
        add("EV-RNT-07", regions.of("rental", "notification-requested"));
        add("EV-FOP-03", regions.of("field-ops", "work-alert-requested"));
        add("EV-ITG-01", regions.of("integration", "source-correction-requested"));
        add("EV-STN-02", regions.of("station", "beacon-inspection-received"));
        add("EV-RPT-01", regions.of("report", "new-report-alert-requested"));
        add("EV-RPT-02", regions.of("report", "reply-alert-requested"));
        add("EV-RPT-03", regions.of("report", "theft-hold-realert-requested"));
        add("EV-RPT-04", regions.of("report", "close-notice-requested"));
        for (String source : List.of("account", "tenant", "policy", "billing", "mileage", "payment", "settlement")) {
            add("EV-COM-01", "central." + source + ".ops-alert-requested");
        }
        for (String source : List.of("rental", "bike", "prediction", "integration")) {
            add("EV-COM-01", regions.of(source, "ops-alert-requested"));
        }
    }

    private void add(String code, String... names) {
        for (String name : names) topics.put(name, new EventType<>(code, 1, JsonNode.class));
    }

    public String[] alerts() {
        return topics.keySet().toArray(String[]::new);
    }

    public record Route(String source, EventType<JsonNode> type) {}

    public Route resolve(String received, EventEnvelope event, boolean cleanup) {
        String topic = retry.matcher(received).replaceFirst("");
        var type = cleanup
                ? switch (topic) {
                    case SESSION -> new EventType<>("EV-ACC-02", 1, JsonNode.class);
                    case WITHDRAWAL -> new EventType<>("EV-ACC-04", 1, JsonNode.class);
                    default -> null;
                }
                : topics.get(topic);
        String tenant = event.tenantId();
        if (type == null
                || !event.is(type)
                || event.schemaVersion() != type.schemaVersion()
                || (tenant != null && (!tenant.matches("[0-9]{3}") || tenant.equals("000")))
                || (!topic.startsWith("central.") && !topic.startsWith(tenant + "."))) {
            throw new UnreadableEventException("알림 발신 토픽·지역·이벤트 판 불일치");
        }
        return new Route(topic.split("\\.", 3)[1].toUpperCase(Locale.ROOT).replace('-', '_'), type);
    }
}
