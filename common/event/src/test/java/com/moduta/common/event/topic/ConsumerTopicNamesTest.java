package com.moduta.common.event.topic;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ConsumerTopicNamesTest {

    private static final String TOPIC = "central.payment.payment-completed";
    private static final String GROUP = "billing-central";

    private static boolean isOwn(String topic) {
        return ConsumerTopicNames.isRetryOrDeadLetter(topic, GROUP);
    }

    @Test
    @DisplayName("설계 4.12 자기 재시도·실패 토픽만 가려낸다. 간격이 하나뿐이면 재시도 토픽 이름에 간격이 붙지 않는다")
    void recognizesOwnTopics() {
        assertThat(isOwn(TOPIC + ".billing-central.retry-1000")).isTrue();
        assertThat(isOwn(TOPIC + ".billing-central.retry")).isTrue();
        assertThat(isOwn(TOPIC + ".billing-central.dlt")).isTrue();

        assertThat(isOwn(TOPIC)).isFalse();
        assertThat(isOwn(TOPIC + ".mileage-central.retry-1000")).isFalse();
        assertThat(isOwn(TOPIC + ".mileage-central.retry")).isFalse();
        assertThat(isOwn(TOPIC + ".mileage-central.dlt")).isFalse();
    }
}
