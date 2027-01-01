package com.moduta.common.event.outbox;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 아웃박스 설정.
 *
 * @param enabled {@code outbox_event} 테이블이 있는 서비스만 켠다
 * @param topics 이 서비스가 보내는 토픽. 앞부분을 뺀 이름({@code ride-ended})이고, 서비스가 뜰 때 만든다
 * @param pollInterval 보낼 것이 있는지 보는 간격(안)
 * @param batchSize 한 번에 집는 줄 수(안)
 * @param retention 보낸 줄을 남겨 두는 기간(안)
 * @param separateTypes 다른 이벤트가 쌓여도 기다리지 않게 전용 스레드로 보낼 이벤트 종류({@code EV-BIL-01}). 없으면 스레드 하나가 모두 보낸다
 */
@ConfigurationProperties("moduta.outbox")
public record OutboxProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue List<String> topics,
        @DefaultValue("500ms") Duration pollInterval,
        @DefaultValue("100") int batchSize,
        @DefaultValue("7d") Duration retention,
        @DefaultValue Set<String> separateTypes) {}
