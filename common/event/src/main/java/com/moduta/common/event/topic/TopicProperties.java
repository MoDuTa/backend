package com.moduta.common.event.topic;

import com.moduta.common.event.RetrySchedule;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 토픽 설정.
 *
 * @param partitions 토픽의 파티션 수(안). 재시도·실패 토픽도 같게 만든다
 * @param replicas 복제 수. -1이면 브로커의 기본값을 쓴다
 * @param retryDelays 보내기와 받기에 실패했을 때의 재시도 간격. 시험만 줄인다
 * @param autoStartup 서비스가 뜰 때 토픽을 만들고 아웃박스를 보내기 시작할지. Kafka가 없는 시험만 끈다
 */
@ConfigurationProperties("moduta.kafka")
public record TopicProperties(
        @DefaultValue("3") int partitions,
        @DefaultValue("-1") short replicas,
        @DefaultValue({"1s", "5s", "30s", "5m"}) List<Duration> retryDelays,
        @DefaultValue("true") boolean autoStartup) {

    public RetrySchedule retrySchedule() {
        return new RetrySchedule(retryDelays);
    }
}
