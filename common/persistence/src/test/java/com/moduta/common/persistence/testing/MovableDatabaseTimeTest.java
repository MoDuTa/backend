package com.moduta.common.persistence.testing;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.persistence.PersistenceTestApplication;
import com.moduta.common.testsupport.IntegrationTest;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 기능 시험의 모양 */
@IntegrationTest
@SpringBootTest(
        classes = PersistenceTestApplication.class,
        properties = {"moduta.service-name=station", "moduta.scope=REGION", "moduta.tenant-id=001"})
class MovableDatabaseTimeTest {

    @Autowired
    DatabaseTime databaseTime;

    @Autowired
    MovableClock clock;

    @Test
    @DisplayName("설계 4.7 움직일 수 있는 시계를 옮기면 DB 시각도 함께 옮겨진다")
    void followsMovableClock() {
        assertThat(databaseTime.now()).isEqualTo(clock.instant());

        Instant before = databaseTime.now();
        clock.advance(Duration.ofHours(24));

        assertThat(databaseTime.now()).isEqualTo(before.plus(Duration.ofHours(24)));
    }
}

/** 저장소 시험의 모양 */
@IntegrationTest
@DataJpaTest(properties = {"moduta.service-name=station", "moduta.scope=REGION", "moduta.tenant-id=001"})
@ContextConfiguration(classes = PersistenceTestApplication.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class MovableDatabaseTimeSliceTest {

    @Autowired
    DatabaseTime databaseTime;

    @Autowired
    MovableClock clock;

    @Test
    @DisplayName("설계 4.7 저장소 시험에서도 DB 시각이 움직일 수 있는 시계를 따른다")
    void followsMovableClock() {
        clock.advance(Duration.ofMinutes(1));

        assertThat(databaseTime.now()).isEqualTo(clock.instant());
    }
}

/** pod 시계만 어긋난 시험의 모양 */
@IntegrationTest
@SpringBootTest(
        classes = {PersistenceTestApplication.class, SeparateDatabaseTimeTest.SeparateTime.class},
        properties = {"moduta.service-name=station", "moduta.scope=REGION", "moduta.tenant-id=001"})
class SeparateDatabaseTimeTest {

    private static final Instant DATABASE_TIME = Instant.parse("2026-12-24T00:00:00Z");

    @TestConfiguration(proxyBeanMethods = false)
    static class SeparateTime {

        @Bean
        DatabaseTime databaseTime() {
            return () -> DATABASE_TIME;
        }
    }

    @Autowired
    DatabaseTime databaseTime;

    @Autowired
    MovableClock clock;

    @Test
    @DisplayName("설계 4.7 시험이 DatabaseTime을 직접 넣으면 pod 시계만 따로 옮길 수 있다")
    void separatesFromMovableClock() {
        clock.advance(Duration.ofMinutes(5));

        assertThat(databaseTime.now()).isEqualTo(DATABASE_TIME);
    }
}
