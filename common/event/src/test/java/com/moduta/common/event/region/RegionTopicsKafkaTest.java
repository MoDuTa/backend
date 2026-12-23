package com.moduta.common.event.region;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.moduta.common.event.region.RegionTestApplication.RideHandler;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.testsupport.WithKafka;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.KafkaTemplate;

/** 중앙 서비스가 지자체마다 따로인 지역 토픽을 받는다. */
@IntegrationTest
@WithKafka
@SpringBootTest(
        classes = RegionTestApplication.class,
        properties = {
            "moduta.service-name=statistics",
            "moduta.scope=CENTRAL",
            "moduta.tenants=001,002",
            "moduta.kafka.retry-delays=100ms,200ms,300ms,400ms",
            "spring.kafka.consumer.properties.metadata.max.age.ms=1000"
        })
class RegionTopicsKafkaTest {

    @Autowired
    RideHandler handler;

    @Autowired
    KafkaTemplate<String, String> kafka;

    @Value("${spring.kafka.bootstrap-servers}")
    String bootstrapServers;

    @Test
    @DisplayName("설계 4.12 뒤에 생긴 지자체의 토픽도 다시 띄우지 않고 처음부터 받고, 실패는 지자체마다 따로인 실패 토픽으로 간다")
    void receivesEveryTenant() throws Exception {
        try (AdminClient admin = AdminClient.create(Map.of("bootstrap.servers", bootstrapServers))) {
            openRegion(admin, "001");
            send("001", "첫 지역");
            await().atMost(Duration.ofSeconds(20)).until(() -> handler.received.contains("001 첫 지역"));

            openRegion(admin, "002");
            send("002", "먼저 온 것");
            send("002", "고장");
            await().atMost(Duration.ofSeconds(40)).until(() -> deadLetters(admin, "002") == 1);

            assertThat(handler.received).contains("002 먼저 온 것");
            assertThat(Collections.frequency(handler.received, "002 고장")).isEqualTo(11);
            assertThat(deadLetters(admin, "001")).isZero();
        }
    }

    /** 지역 서비스가 뜨면서 자기 토픽을 만드는 것과 같다. */
    private static void openRegion(AdminClient admin, String tenantId) throws Exception {
        admin.createTopics(List.of(new NewTopic(tenantId + ".rental.ride-ended", 3, (short) 1)))
                .all()
                .get();
    }

    private void send(String tenantId, String name) {
        kafka.send(tenantId + ".rental.ride-ended", "k", """
                        {"eventId":"%s","eventType":"EV-RNT-03","schemaVersion":1,
                         "occurredAt":"2026-12-22T09:00:00+09:00","tenantId":"%s","payload":{"name":"%s"}}""".formatted(UUID.randomUUID(), tenantId, name))
                .join();
    }

    private static long deadLetters(AdminClient admin, String tenantId) throws Exception {
        long total = 0;
        for (int partition = 0; partition < 3; partition++) {
            TopicPartition target =
                    new TopicPartition(tenantId + ".rental.ride-ended.statistics-central.dlt", partition);
            total += admin.listOffsets(Map.of(target, OffsetSpec.latest()))
                    .partitionResult(target)
                    .get()
                    .offset();
        }
        return total;
    }
}
