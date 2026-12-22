package com.moduta.common.event.topic;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.apache.kafka.clients.admin.NewTopic;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaAdminOperations;
import org.springframework.kafka.listener.MessageListenerContainer;

/**
 * 보내는 토픽과, 받는 토픽마다 붙는 재시도·실패 토픽을 만든다. 이미 있는 토픽은 파티션이 설정보다 적을 때만 늘린다.
 *
 * <p>받기를 시작하기 전에 만든다. Kafka에 닿지 못해도 서비스는 뜨고, 만들 때까지 다시 해 본다.
 */
final class TopicCreator implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(TopicCreator.class);
    private static final long RETRY_SECONDS = 10;

    private final KafkaAdminOperations admin;
    private final KafkaListenerEndpointRegistry listeners;
    private final Collection<String> publishedTopics;
    private final String consumerGroup;
    private final TopicProperties properties;

    private volatile @Nullable ScheduledExecutorService retrying;
    private volatile boolean running;

    TopicCreator(
            KafkaAdminOperations admin,
            KafkaListenerEndpointRegistry listeners,
            Collection<String> publishedTopics,
            String consumerGroup,
            TopicProperties properties) {
        this.admin = admin;
        this.listeners = listeners;
        this.publishedTopics = publishedTopics;
        this.consumerGroup = consumerGroup;
        this.properties = properties;
    }

    @Override
    public void start() {
        running = true;
        NewTopic[] topics = topicNames().stream()
                .map(name -> new NewTopic(name, properties.partitions(), properties.replicas()))
                .toArray(NewTopic[]::new);
        if (topics.length == 0 || create(topics)) {
            return;
        }
        ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().name("topic-creator").daemon().factory());
        retrying = worker;
        var unused = worker.scheduleWithFixedDelay(
                () -> {
                    if (create(topics)) {
                        worker.shutdown();
                    }
                },
                RETRY_SECONDS,
                RETRY_SECONDS,
                TimeUnit.SECONDS);
    }

    private Set<String> topicNames() {
        Set<String> names = new LinkedHashSet<>(publishedTopics);
        for (MessageListenerContainer container : listeners.getAllListenerContainers()) {
            String[] topics = container.getContainerProperties().getTopics();
            for (String topic : topics == null ? new String[0] : topics) {
                if (ConsumerTopicNames.isRetryOrDeadLetter(topic, consumerGroup)) {
                    names.add(topic);
                }
            }
        }
        return names;
    }

    private boolean create(NewTopic... topics) {
        try {
            admin.createOrModifyTopics(topics);
            // 두 pod가 함께 만들면 '이미 있음'에 가려 다른 토픽의 실패가 드러나지 않는다. 없는 토픽이 있으면 예외가 난다
            admin.describeTopics(Stream.of(topics).map(NewTopic::name).toArray(String[]::new));
            log.info(
                    "토픽을 확인했습니다: {}",
                    List.of(topics).stream().map(NewTopic::name).toList());
            return true;
        } catch (RuntimeException e) {
            log.warn("토픽을 만들지 못했습니다. {}초마다 다시 합니다", RETRY_SECONDS, e);
            return false;
        }
    }

    @Override
    public void stop() {
        running = false;
        ScheduledExecutorService worker = retrying;
        if (worker != null) {
            worker.shutdownNow();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public boolean isAutoStartup() {
        return properties.autoStartup();
    }

    /** 이벤트를 받는 컨테이너와 아웃박스 발송기보다 먼저 돈다. */
    @Override
    public int getPhase() {
        return 0;
    }
}
