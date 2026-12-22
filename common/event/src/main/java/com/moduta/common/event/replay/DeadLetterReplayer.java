package com.moduta.common.event.replay;

import com.moduta.common.event.topic.ConsumerTopicNames;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;

/**
 * 이 서비스의 실패 토픽에 쌓인 이벤트를 원래 토픽으로 다시 보낸다(디렉터리 설계 4.12).
 *
 * <p>원래 토픽을 받는 다른 서비스도 다시 받는다. 이미 처리한 것은 각자의 중복 방지가 거른다. {@code processed_event} 기록이 남아 있는 동안만 거르므로 오래된 이벤트는 돌리기 전에 설계의 조건을 확인한다.
 *
 * <p>어디까지 보냈는지는 Kafka에 남기므로 다시 돌려도 새로 쌓인 것만 보낸다. 그 위치의 보관 기간이 지나면 남아 있는 것을 처음부터 보낸다.
 */
class DeadLetterReplayer {

    private final ConsumerFactory<String, String> consumers;
    private final KafkaTemplate<String, String> kafka;
    private final String consumerGroup;

    DeadLetterReplayer(
            ConsumerFactory<String, String> consumers, KafkaTemplate<String, String> kafka, String consumerGroup) {
        this.consumers = consumers;
        this.kafka = kafka;
        this.consumerGroup = consumerGroup;
    }

    /**
     * 시작할 때까지 쌓인 것만 보낸다. 보낸 뒤 또 실패해 돌아온 것을 되풀이하지 않는다.
     *
     * @param topic 원래 토픽의 전체 이름({@code central.payment.payment-completed})
     * @return 다시 보낸 수
     */
    int replay(String topic) {
        String deadLetters = topic + ConsumerTopicNames.deadLetterSuffix(consumerGroup);
        Properties overrides = new Properties();
        overrides.setProperty(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        // 서비스 설정이 latest여도 처음 돌릴 때 쌓인 것을 건너뛰지 않는다
        overrides.setProperty(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        try (Consumer<String, String> consumer =
                consumers.createConsumer(consumerGroup + "-dlt-replay", null, null, overrides)) {
            List<TopicPartition> partitions = consumer.partitionsFor(deadLetters).stream()
                    .map(info -> new TopicPartition(info.topic(), info.partition()))
                    .toList();
            if (partitions.isEmpty()) {
                throw new IllegalArgumentException("실패 토픽이 없습니다: " + deadLetters);
            }
            consumer.assign(partitions);
            Map<TopicPartition, Long> ends = consumer.endOffsets(partitions);
            int count = 0;
            while (!isDone(consumer, ends)) {
                List<ConsumerRecord<String, String>> batch = new ArrayList<>();
                ConsumerRecords<String, String> polled = consumer.poll(Duration.ofSeconds(1));
                for (ConsumerRecord<String, String> record : polled) {
                    TopicPartition partition = new TopicPartition(record.topic(), record.partition());
                    if (record.offset() < ends.getOrDefault(partition, 0L)) {
                        batch.add(record);
                    }
                }
                // 하나라도 보내지 못하면 여기서 끝난다. 위치를 남기지 않아 다음에 이 묶음부터 다시 보낸다
                batch.stream()
                        .map(record -> kafka.send(topic, record.key(), record.value()))
                        .toList()
                        .forEach(sent -> sent.join());
                count += batch.size();
                commitUpTo(consumer, ends);
            }
            return count;
        }
    }

    private static boolean isDone(Consumer<String, String> consumer, Map<TopicPartition, Long> ends) {
        return ends.entrySet().stream().allMatch(end -> consumer.position(end.getKey()) >= end.getValue());
    }

    /** 시작한 뒤에 쌓인 것까지 읽었을 수 있으므로 끝을 넘지 않게 남긴다. */
    private static void commitUpTo(Consumer<String, String> consumer, Map<TopicPartition, Long> ends) {
        ends.forEach((partition, end) -> {
            long position = Math.min(consumer.position(partition), end);
            consumer.commitSync(Map.of(partition, new OffsetAndMetadata(position)));
        });
    }
}
