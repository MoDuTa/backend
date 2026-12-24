package com.moduta.common.testsupport;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.containers.GenericContainer;

/** 서비스 통합 시험에 쓰는 Redis. 시작과 종료는 시험 컨텍스트가 관리한다. */
@TestConfiguration(proxyBeanMethods = false)
public class RedisTestConfiguration {
    @Bean
    @ServiceConnection(name = "redis")
    public GenericContainer<?> redisContainer() {
        return new GenericContainer<>(TestImages.get("redis")).withExposedPorts(6379);
    }
}
