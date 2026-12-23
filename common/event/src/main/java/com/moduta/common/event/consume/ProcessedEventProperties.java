package com.moduta.common.event.consume;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 받은 이벤트의 중복 방지 설정.
 *
 * @param enabled {@code processed_event} 테이블이 있는 서비스만 켠다. 끄면 업무 테이블의 유일 제약과 조건을 건 갱신이 중복을 막아야 한다
 * @param retention 처리한 기록을 남겨 두는 기간(안)
 */
@ConfigurationProperties("moduta.processed-event")
public record ProcessedEventProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("30d") Duration retention) {}
