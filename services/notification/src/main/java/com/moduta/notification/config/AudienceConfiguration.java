package com.moduta.notification.config;

import com.moduta.common.event.consume.EventProcessor;
import com.moduta.notification.application.audience.*;
import com.moduta.notification.infra.event.consume.NoticeAudienceHandler;
import java.time.*;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.*;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.event.TransactionalEventListener;

/** F-NTF-05 공지 게시·열람·삭제 P1. 제공자별 계약을 맞추기 전에는 격리 시험에만 연결한다. */
@Configuration(proxyBeanMethods = false)
@Profile("local | test")
@ConditionalOnProperty(name = "moduta.notification.audience.synthetic-enabled", havingValue = "true")
public class AudienceConfiguration {
    @Bean
    NoticeAudienceHandler noticeAudienceHandler(EventProcessor processor, ReceiveAudienceBatch receive) {
        return new NoticeAudienceHandler(processor, receive);
    }

    @Bean
    CheckAfterCommit checkAfterCommit(JdbcClient jdbc, RecoverNoticeAudience recover) {
        return new CheckAfterCommit(jdbc, recover, new ThreadPoolTaskScheduler());
    }

    // 새 주기 작업 없이 게시·수신 커밋마다 한 번만 확인한다. 재시작으로 잃은 타이머는 DB에서 다시 찾는다.
    @RequiredArgsConstructor
    @Slf4j
    static class CheckAfterCommit {
        private final JdbcClient jdbc;
        private final RecoverNoticeAudience recover;
        private final Set<String> pending = ConcurrentHashMap.newKeySet();
        private final ThreadPoolTaskScheduler timer;
        private static final List<Integer> RETRY_SECONDS = List.of(1, 5, 30);

        @jakarta.annotation.PostConstruct
        void start() {
            timer.setThreadNamePrefix("notice-audience-");
            timer.initialize();
        }

        @jakarta.annotation.PreDestroy
        void stop() {
            timer.shutdown();
        }

        @EventListener(ApplicationReadyEvent.class)
        void resume() {
            jdbc.sql("""
                SELECT notice_id,clock_timestamp(),(audience->>'sendValidUntil')::timestamptz
                FROM notice n WHERE notice_type='IMPORTANT' AND status='POSTED'
                  AND (audience->>'sendValidUntil')::timestamptz>clock_timestamp()
                  AND EXISTS(SELECT FROM audience_source s WHERE s.notice_id=n.notice_id
                     AND (s.batch_total IS NULL OR s.batch_total>(SELECT count(*) FROM audience_batch b
                       WHERE b.notice_id=n.notice_id AND b.source_service=s.source_service AND b.scope_key=s.scope_key
                         AND b.tenant_id IS NOT DISTINCT FROM s.tenant_id)))
                """)
                    .query((rs, n) -> new AudienceRequest.CheckRequested(
                            rs.getString(1),
                            rs.getObject(2, OffsetDateTime.class),
                            rs.getObject(3, OffsetDateTime.class)))
                    .list()
                    .forEach(this::committed);
        }

        @TransactionalEventListener
        void committed(AudienceRequest.CheckRequested check) {
            var remaining = Duration.between(check.now(), check.until());
            if (remaining.isNegative() || remaining.isZero()) return;
            schedule(
                    check.noticeId(),
                    remaining.dividedBy(2).compareTo(Duration.ofMinutes(1)) < 0
                            ? remaining.dividedBy(2)
                            : Duration.ofMinutes(1),
                    0);
        }

        private void schedule(String id, Duration delay, int attempt) {
            if (!pending.add(id)) return;
            var unused = timer.schedule(
                    () -> {
                        pending.remove(id);
                        try {
                            recover.execute(id);
                        } catch (DataAccessException | TransactionException failure) {
                            if (attempt >= RETRY_SECONDS.size()) {
                                log.error(
                                        "중요 공지 대상 복구 요청 저장 실패 noticeId={} error={}",
                                        id,
                                        failure.getClass().getSimpleName());
                                return;
                            }
                            schedule(id, Duration.ofSeconds(RETRY_SECONDS.get(attempt)), attempt + 1);
                        }
                    },
                    timer.getClock().instant().plus(delay));
        }
    }
}
