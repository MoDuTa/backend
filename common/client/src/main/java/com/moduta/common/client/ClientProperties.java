package com.moduta.common.client;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 서비스 사이 호출의 설정.
 *
 * @param timeout 한 번 부르고 기다리는 시간. 연결부터 응답까지다(공통 API·DB 규격 3.2의 5번)
 * @param retries 응답이 없을 때 다시 부르는 횟수(안). {@code Idempotency-Key}가 있는 호출에만 쓴다
 */
@ConfigurationProperties("moduta.client")
record ClientProperties(
        @DefaultValue("3s") Duration timeout,
        @DefaultValue("1") int retries) {}
