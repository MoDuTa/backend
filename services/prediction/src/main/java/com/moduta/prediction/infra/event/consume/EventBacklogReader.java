package com.moduta.prediction.infra.event.consume;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.event.topic.ConsumerTopicNames;
import com.moduta.common.event.topic.RegionTopics;
import com.moduta.prediction.application.port.EventBacklogPort;
import com.moduta.prediction.domain.refresh.EventBacklog;
import com.moduta.prediction.domain.refresh.EventBacklog.State;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.ListOffsetsResult.ListOffsetsResultInfo;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.KafkaFuture;
import org.apache.kafka.common.TopicPartition;
import org.springframework.kafka.core.KafkaAdminOperations;
import org.springframework.stereotype.Component;

/**
 * 재고·이용 이벤트를 어디까지 처리했는지 컨슈머 그룹의 커밋 위치로 본다(D-PRD-27·43).
 *
 * <p>이벤트의 시각은 rental이 Kafka로 보낸 시각이다. 처리에 실패한 이벤트는 재시도 토픽으로 옮기고 원래 토픽은 커밋하므로 재시도 토픽도 함께 본다. 받는 쪽이
 * {@code groupId}를 적지 않아 재시도 토픽도 같은 그룹이 커밋한다. 끝내 처리하지 못해 실패 토픽으로 간 것은 기다려도 오지 않으므로 보지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class EventBacklogReader implements EventBacklogPort {

    /** 한 번 보는 데 쓰는 시간. 다시 보는 간격 5초(안)보다 짧게 둔다. */
    private static final Duration TIME_LIMIT = Duration.ofSeconds(4);

    private final KafkaAdminOperations admin;
    private final RegionTopics regionTopics;
    private final DeploymentNames names;

    @Override
    public EventBacklog check(OffsetDateTime snapshotAt, OffsetDateTime limit) {
        List<String> stockTopics = topics("station-stock-changed");
        List<String> usageTopics = Stream.of("rent-confirmed", "ride-ended")
                .flatMap(event -> topics(event).stream())
                .toList();
        AdminClient client;
        try {
            client = AdminClient.create(admin.getConfigurationProperties());
        } catch (KafkaException e) {
            // Kafka 주소를 풀지 못하면 만들 때 예외가 난다
            log.warn("Kafka에 닿지 못해 재고와 이용 이벤트가 모두 밀린 것으로 봅니다", e);
            return new EventBacklog(State.LAGGED, State.LAGGED);
        }
        try {
            // 시간 한도를 함께 쓴다. 재고를 확인하지 못하면 예측 API를 부르지 못하므로 재고를 먼저 본다
            Reader reader = new Reader(client);
            State stock = state(reader, stockTopics, snapshotAt, limit);
            return new EventBacklog(stock, state(reader, usageTopics, snapshotAt, limit));
        } finally {
            // 기본값은 답이 없는 요청이 끝날 때까지 기다린다
            client.close(Duration.ZERO);
        }
    }

    /** 재고와 이용은 따로 읽는다. 한쪽 토픽에만 장애가 나면 그쪽만 밀린 것으로 본다. */
    private State state(Reader reader, List<String> mainTopics, OffsetDateTime snapshotAt, OffsetDateTime limit) {
        try {
            return read(reader, mainTopics, snapshotAt, limit).state(mainTopics);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("이벤트의 소비 위치를 확인하다가 멈췄습니다", e);
        } catch (ExecutionException | TimeoutException | KafkaException e) {
            log.warn("소비 위치를 확인하지 못해 밀린 것으로 봅니다: {}", mainTopics, e);
            return State.LAGGED;
        }
    }

    private List<String> topics(String event) {
        return List.of(regionTopics.of("rental", event));
    }

    /** 커밋 위치를 먼저 읽는다. 끝을 먼저 읽으면 그사이 처리한 만큼 더 처리한 것처럼 보인다. */
    private Positions read(Reader reader, List<String> mainTopics, OffsetDateTime snapshotAt, OffsetDateTime limit)
            throws InterruptedException, ExecutionException, TimeoutException {
        String retrySuffix = ConsumerTopicNames.retrySuffix(names.consumerGroup());
        Set<String> existing = reader.get(reader.client.listTopics().names());
        List<String> topics = existing.stream()
                .filter(name -> mainTopics.stream()
                        .anyMatch(topic -> name.equals(topic) || name.startsWith(topic + retrySuffix)))
                .toList();
        List<TopicPartition> partitions =
                reader.get(reader.client.describeTopics(topics).allTopicNames()).values().stream()
                        .flatMap(topic -> topic.partitions().stream()
                                .map(partition -> new TopicPartition(topic.name(), partition.partition())))
                        .toList();
        List<TopicPartition> mainPartitions = partitions.stream()
                .filter(partition -> mainTopics.contains(partition.topic()))
                .toList();

        Map<TopicPartition, OffsetAndMetadata> committed = reader.get(
                reader.client.listConsumerGroupOffsets(names.consumerGroup()).partitionsToOffsetAndMetadata());
        Map<TopicPartition, Long> starts = reader.offsets(partitions, OffsetSpec.earliest());
        Map<TopicPartition, Long> ends = reader.offsets(partitions, OffsetSpec.latest());
        Map<TopicPartition, Long> positions = new HashMap<>(starts);
        committed.forEach((partition, offset) -> {
            // 커밋한 적이 없는 파티션은 null로 올 수 있다
            if (offset != null) {
                positions.computeIfPresent(partition, (key, start) -> Math.max(start, offset.offset()));
            }
        });
        return new Positions(
                positions,
                ends,
                reader.offsets(
                        mainPartitions,
                        OffsetSpec.forTimestamp(snapshotAt.toInstant().toEpochMilli())),
                reader.offsets(
                        mainPartitions,
                        OffsetSpec.forTimestamp(limit.toInstant().toEpochMilli())));
    }

    /** 여러 번 나눠 읽어도 모두 합쳐 시간 한도를 넘지 않게 한다. */
    private static final class Reader {

        private final AdminClient client;
        private final long deadline = System.nanoTime() + TIME_LIMIT.toNanos();

        Reader(AdminClient client) {
            this.client = client;
        }

        <T> T get(KafkaFuture<T> future) throws InterruptedException, ExecutionException, TimeoutException {
            return future.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        }

        Map<TopicPartition, Long> offsets(Collection<TopicPartition> partitions, OffsetSpec spec)
                throws InterruptedException, ExecutionException, TimeoutException {
            Map<TopicPartition, OffsetSpec> request =
                    partitions.stream().collect(Collectors.toMap(partition -> partition, partition -> spec));
            Map<TopicPartition, ListOffsetsResultInfo> found =
                    get(client.listOffsets(request).all());
            return found.entrySet().stream()
                    .collect(Collectors.toMap(
                            Map.Entry::getKey, entry -> entry.getValue().offset()));
        }
    }

    /**
     * 파티션마다의 위치
     *
     * @param positions 다음에 처리할 위치. 커밋한 적이 없으면 남아 있는 첫 이벤트
     * @param ends 다음에 들어올 위치
     * @param snapshotOffsets 입력을 모으는 시각이나 그 뒤에 보낸 첫 이벤트. 없으면 음수
     * @param limitOffsets 밀린 것으로 보는 시각이나 그 뒤에 보낸 첫 이벤트. 없으면 음수
     */
    private record Positions(
            Map<TopicPartition, Long> positions,
            Map<TopicPartition, Long> ends,
            Map<TopicPartition, Long> snapshotOffsets,
            Map<TopicPartition, Long> limitOffsets) {

        State state(List<String> mainTopics) {
            Set<String> found =
                    snapshotOffsets.keySet().stream().map(TopicPartition::topic).collect(Collectors.toSet());
            if (!found.containsAll(mainTopics) || hasRetryLeft(mainTopics)) {
                return State.LAGGED;
            }
            if (isDone(mainTopics, snapshotOffsets)) {
                return State.DONE;
            }
            return isDone(mainTopics, limitOffsets) ? State.RECENT_LEFT : State.LAGGED;
        }

        private boolean isDone(List<String> mainTopics, Map<TopicPartition, Long> until) {
            return until.entrySet().stream()
                    .filter(entry -> mainTopics.contains(entry.getKey().topic()))
                    .allMatch(entry -> {
                        long offset = entry.getValue();
                        TopicPartition partition = entry.getKey();
                        return at(positions, partition) >= (offset < 0 ? at(ends, partition) : offset);
                    });
        }

        /** 재시도 토픽은 언제 보낸 것이든 하나라도 남으면 밀린 것이다. */
        private boolean hasRetryLeft(List<String> mainTopics) {
            return ends.entrySet().stream()
                    .filter(entry -> !mainTopics.contains(entry.getKey().topic()))
                    .filter(entry -> mainTopics.stream()
                            .anyMatch(topic -> entry.getKey().topic().startsWith(topic + ".")))
                    .anyMatch(entry -> at(positions, entry.getKey()) < entry.getValue());
        }

        private static long at(Map<TopicPartition, Long> offsets, TopicPartition partition) {
            Long offset = offsets.get(partition);
            if (offset == null) {
                throw new IllegalStateException("파티션의 위치가 없습니다: " + partition);
            }
            return offset;
        }
    }
}
