package com.moduta.common.persistence.testing;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.persistence.PersistenceAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * 시험이 {@link MovableClock} 빈을 넣으면 {@link DatabaseTime}도 그 시계를 따른다(디렉터리 설계 4.7).
 *
 * <p>이 픽스처가 있으면 저절로 적용된다. 시계 빈의 반환 타입은 {@code Clock}이 아니라 {@code MovableClock}으로 적는다. {@code Clock}으로 적으면 이 빈이 생기지 않아 실제 DB 시각을 읽는다.
 *
 * <p>DB 시각을 pod 시계와 따로 움직이는 시험은 {@code DatabaseTime} 빈을 직접 넣는다.
 */
@AutoConfiguration(before = PersistenceAutoConfiguration.class)
public class MovableDatabaseTimeAutoConfiguration {

    @Bean
    @ConditionalOnBean(MovableClock.class)
    @ConditionalOnMissingBean
    DatabaseTime movableDatabaseTime(MovableClock clock) {
        return clock::instant;
    }
}
