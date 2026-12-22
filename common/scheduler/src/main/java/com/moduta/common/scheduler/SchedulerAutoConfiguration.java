package com.moduta.common.scheduler;

import com.moduta.common.core.deployment.DeploymentAutoConfiguration;
import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.cleanup.ExpiredRows;
import com.moduta.common.persistence.idempotency.IdempotencyAutoConfiguration;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.annotation.AnnotationMatchingPointcut;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Role;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 주기 작업을 한 pod만 돌게 한다(디렉터리 설계 4.5).
 *
 * <p>작업은 {@code @Scheduled}와 {@code @SchedulerLock}을 직접 붙인다. 이름은 기능 번호, 유지 시간은 공통 API·DB 규격 10장을 따른다.
 */
@AutoConfiguration(
        after = {
            DeploymentAutoConfiguration.class,
            JdbcTemplateAutoConfiguration.class,
            IdempotencyAutoConfiguration.class
        },
        afterName = {
            "com.moduta.common.event.outbox.OutboxAutoConfiguration",
            "com.moduta.common.event.consume.EventAutoConfiguration"
        })
@ConditionalOnBean(DeploymentNames.class)
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
@EnableScheduling
// 잠금이 먼저, 실행 기록이 그 안쪽에서 돈다. 건너뛴 회차를 실행으로 세지 않기 위해서다
@EnableSchedulerLock(defaultLockAtMostFor = "30m", order = SchedulerAutoConfiguration.LOCK_ORDER)
public class SchedulerAutoConfiguration {

    static final int LOCK_ORDER = 0;

    @Bean
    LockProvider lockProvider(JdbcTemplate jdbc) {
        return new JdbcTemplateLockProvider(JdbcTemplateLockProvider.Configuration.builder()
                .withJdbcTemplate(jdbc)
                .usingDbTime()
                .build());
    }

    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    static DefaultPointcutAdvisor jobRunAdvisor(
            ObjectProvider<MeterRegistry> meters,
            ObjectProvider<DeploymentNames> names,
            ObjectProvider<BusinessNumbers> numbers) {
        var advisor = new DefaultPointcutAdvisor(
                AnnotationMatchingPointcut.forMethodAnnotation(SchedulerLock.class),
                new LazyJobRunInterceptor(() -> new JobRunInterceptor(
                        meters.getIfAvailable(SimpleMeterRegistry::new), names.getObject(), numbers.getObject())));
        advisor.setOrder(LOCK_ORDER + 1);
        return advisor;
    }

    @Bean
    @ConditionalOnBean(ExpiredRows.class)
    ExpiredRowsCleanupScheduler expiredRowsCleanupScheduler(List<ExpiredRows> targets) {
        return new ExpiredRowsCleanupScheduler(targets);
    }
}
