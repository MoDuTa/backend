package com.moduta.common.persistence.idempotency;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 공통 멱등 키 설정.
 *
 * @param enabled {@code idempotency_key} 테이블이 있는 서비스만 켠다
 * @param retention 결과를 고정해 두는 시간(안)
 */
@ConfigurationProperties("moduta.idempotency")
record IdempotencyProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("24h") Duration retention) {}
