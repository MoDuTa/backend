package com.moduta.common.event.topic;

/**
 * 받는 서비스마다 따로 두는 재시도·실패 토픽의 이름(디렉터리 설계 4.12).
 *
 * <p>{@code central.payment.payment-completed.billing-central.retry-1000}, {@code ….billing-central.dlt}
 */
public final class ConsumerTopicNames {

    private ConsumerTopicNames() {}

    /** 뒤에 {@code -1000}처럼 간격(밀리초)이 붙는다. 간격이 하나뿐이면 붙지 않는다. */
    public static String retrySuffix(String consumerGroup) {
        return "." + consumerGroup + ".retry";
    }

    public static String deadLetterSuffix(String consumerGroup) {
        return "." + consumerGroup + ".dlt";
    }

    static boolean isRetryOrDeadLetter(String topic, String consumerGroup) {
        String retry = retrySuffix(consumerGroup);
        return topic.contains(retry + "-") || topic.endsWith(retry) || isDeadLetter(topic, consumerGroup);
    }

    static boolean isDeadLetter(String topic, String consumerGroup) {
        return topic.endsWith(deadLetterSuffix(consumerGroup));
    }
}
