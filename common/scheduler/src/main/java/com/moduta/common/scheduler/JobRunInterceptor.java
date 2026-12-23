package com.moduta.common.scheduler;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.core.number.BusinessNumbers;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.AnnotatedElementUtils;

/** 잠금을 잡고 실제로 돈 주기 작업의 걸린 시간과 결과를 남긴다. 잠금을 못 잡아 건너뛴 회차는 여기까지 오지 않는다. */
final class JobRunInterceptor implements MethodInterceptor {

    private static final Logger log = LoggerFactory.getLogger(JobRunInterceptor.class);

    private final MeterRegistry meters;
    private final DeploymentNames names;
    private final BusinessNumbers numbers;

    JobRunInterceptor(MeterRegistry meters, DeploymentNames names, BusinessNumbers numbers) {
        this.meters = meters;
        this.names = names;
        this.numbers = numbers;
    }

    @Override
    public @Nullable Object invoke(MethodInvocation call) throws Throwable {
        SchedulerLock lock = AnnotatedElementUtils.findMergedAnnotation(call.getMethod(), SchedulerLock.class);
        String job = lock == null ? call.getMethod().getName() : lock.name();
        LogContext.put(LogContext.REQUEST_ID, numbers.next());
        LogContext.put(LogContext.SERVICE, names.serviceName());
        LogContext.put(
                LogContext.TENANT_ID, names.tenantId().map(id -> id.value()).orElse(null));
        LogContext.put(LogContext.JOB, job);
        Timer.Sample sample = Timer.start(meters);
        String outcome = "failure";
        try {
            Object result = call.proceed();
            outcome = "success";
            return result;
        } catch (Throwable e) {
            // 원인은 Spring이 오류로 남긴다. 그 로그에는 요청 번호가 없어 여기서 잇는다
            log.warn("주기 작업이 실패했습니다: {} {}", job, e.toString());
            throw e;
        } finally {
            sample.stop(meters.timer("moduta.scheduler.job", "job", job, "outcome", outcome));
            LogContext.clear();
        }
    }
}
