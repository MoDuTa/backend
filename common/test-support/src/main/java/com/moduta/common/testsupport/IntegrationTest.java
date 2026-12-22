package com.moduta.common.testsupport;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.junit.jupiter.api.Tag;
import org.springframework.boot.testcontainers.context.ImportTestcontainers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

/** 컨테이너를 쓰는 시험에 붙인다. {@code integrationTest} 태스크가 이 시험만 돌린다. */
@Documented
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Tag("integration")
@ActiveProfiles("test")
// @DataJpaTest가 내장 DB로 바꿔치지 않게 한다. @ImportTestcontainers로 넣은 주소는 시험 DB로 알아보지 못한다
// 시험은 서비스가 뜰 때 Flyway로 테이블을 만든다. 배포에서는 전용 Job이 한다
// 지역 토픽을 받는 중앙 서비스가 뜨도록 지자체 목록을 넣는다
// Kafka로 받고 보내는 일과 주기 작업은 끈다. 개발자 컴퓨터의 Kafka에 붙지 않고, 시험 도중 저절로 도는 것이 없다
@TestPropertySource(
        properties = {
            "spring.test.database.replace=none",
            "spring.flyway.enabled=true",
            "spring.kafka.listener.auto-startup=false",
            "moduta.kafka.auto-startup=false",
            "moduta.scheduler.enabled=false",
            "moduta.tenants=001,002"
        })
@ImportTestcontainers(PostgresTestContainer.class)
public @interface IntegrationTest {}
