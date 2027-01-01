package com.moduta.notification.infra.event.consume;

import com.moduta.common.event.*;
import com.moduta.common.event.consume.*;
import com.moduta.notification.application.audience.*;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import tools.jackson.databind.JsonNode;

/** F-NTF-05 공지 게시·열람·삭제 P1. #796 협의 전 합성 회신만 구독한다. */
@RequiredArgsConstructor
public class NoticeAudienceHandler {
    private final EventProcessor processor;
    private final ReceiveAudienceBatch receive;

    @KafkaListener(
            topics = {
                "#{@regionTopics.of('rental','notice-audience-replied')}",
                "central.billing.notice-audience-replied",
                "central.account.notice-audience-replied"
            })
    public void handle(
            EventEnvelope event,
            @Header(KafkaHeaders.RECEIVED_TOPIC) String topic,
            @Header(KafkaHeaders.RECEIVED_KEY) String key) {
        String source = switch (event.eventType()) {
            case "EV-RNT-14" -> "RENTAL";
            case "EV-BIL-04" -> "BILLING";
            case "EV-ACC-15" -> "ACCOUNT";
            default -> throw new UnreadableEventException("알 수 없는 공지 대상 회신입니다");
        };
        String prefix = source.equals("RENTAL") ? event.tenantId() : "central";
        String expected = prefix + "." + source.toLowerCase(Locale.ROOT) + ".notice-audience-replied";
        if (!topic.equals(expected) && !topic.startsWith(expected + ".notification-central.retry"))
            throw new UnreadableEventException("공지 대상 회신 토픽 불일치");
        processor.process(event, new EventType<>(event.eventType(), 1, JsonNode.class), payload -> {
            var batch = AudienceBatch.read(payload, event.tenantId());
            if (!source.equals(batch.source()) || !batch.noticeId().equals(key))
                throw new UnreadableEventException("공지 대상 회신 제공처 또는 공지 번호 불일치");
            receive.execute(batch);
        });
    }
}
