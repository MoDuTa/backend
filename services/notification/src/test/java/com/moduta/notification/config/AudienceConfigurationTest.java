package com.moduta.notification.config;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.moduta.notification.application.audience.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** F-NTF-05 공지 게시·열람·삭제 P1-3 */
class AudienceConfigurationTest {
    @Test
    @DisplayName("F-NTF-05 P1 짧은 기한 안에 한 번 점검하고 DB 실패 시 세 번까지만 다시 시도한다")
    void boundedRetry() {
        var recover = mock(RecoverNoticeAudience.class);
        var timer = mock(ThreadPoolTaskScheduler.class);
        var now = OffsetDateTime.parse("2035-01-01T10:00:00+09:00");
        when(timer.getClock()).thenReturn(Clock.fixed(now.toInstant(), ZoneOffset.UTC));
        var tasks = new ArrayDeque<Runnable>();
        var times = new ArrayList<Instant>();
        doAnswer(call -> {
                    tasks.add(call.getArgument(0, Runnable.class));
                    times.add(call.getArgument(1, Instant.class));
                    return null;
                })
                .when(timer)
                .schedule(any(Runnable.class), any(Instant.class));
        doThrow(new DataAccessResourceFailureException("합성 장애")).when(recover).execute("notice");
        var checks = new AudienceConfiguration.CheckAfterCommit(mock(JdbcClient.class), recover, timer);
        var event = new AudienceRequest.CheckRequested("notice", now, now.plusSeconds(20));
        checks.committed(event);
        checks.committed(event);
        assertThat(tasks).hasSize(1);
        for (int i = 0; i < 4; i++) tasks.remove().run();
        verify(recover, times(4)).execute("notice");
        assertThat(tasks).isEmpty();
        assertThat(times)
                .containsExactly(
                        now.toInstant().plusSeconds(10),
                        now.toInstant().plusSeconds(1),
                        now.toInstant().plusSeconds(5),
                        now.toInstant().plusSeconds(30));
    }
}
