package com.moduta.notification.config;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.notification.application.audience.*;
import com.moduta.notification.application.notice.*;
import com.moduta.notification.application.notice.dto.*;
import java.time.*;
import java.util.List;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** F-NTF-05 공지 게시·열람·삭제 P1-3. 재기동 때 찾은 공지와 실제 요청한 범위를 따로 확인한다. */
@IntegrationTest
@SpringBootTest
class AudienceResumeIntegrationTest {
    @Autowired
    JdbcClient jdbc;

    @Autowired
    PostNotice post;

    @Autowired
    RemoveNotice remove;

    @Autowired
    ReceiveAudienceBatch receive;

    @Autowired
    RecoverNoticeAudience recover;

    @Test
    @DisplayName("F-NTF-05 P1-3 재기동 시 미완료 공지만 예약하고 전국 Rental과 완료한 제공처는 요청에서 뺀다")
    void resume() {
        var partial = rental();
        reply(partial, 2, 3);
        var silent = rental();
        var mixed = publish(List.of("001"), "RENTAL", "BILLING");
        reply(mixed, 1, 1);
        var deferred = publish(List.of(), "RENTAL");

        var complete = rental();
        reply(complete, 1, 2);
        reply(complete, 2, 2);
        reply(rental(), 0, 0);
        remove.execute(rental().getNoticeId(), "poster");
        var expired = rental();
        jdbc.sql("""
            UPDATE notice SET posted_at=clock_timestamp()-interval '2 days',
                audience=jsonb_set(audience,'{sendValidUntil}',to_jsonb(clock_timestamp()-interval '1 day'))
            WHERE notice_id=?
            """).param(expired.getNoticeId()).update();
        var initial = OutboxEvents.ofType(jdbc, "EV-NTF-02");

        // 게시 때의 예약이 없는 새 점검기로 실제 조회와 복구를 잇고, 대기만 생략한다.
        var timer = mock(ThreadPoolTaskScheduler.class);
        var clock = Clock.fixed(Instant.now(), ZoneOffset.UTC);
        when(timer.getClock()).thenReturn(clock);
        var checks = spy(new AudienceConfiguration.CheckAfterCommit(jdbc, recover, timer));
        checks.resume();
        var candidates = ArgumentCaptor.forClass(AudienceRequest.CheckRequested.class);
        verify(checks, times(4)).committed(candidates.capture());
        assertThat(candidates.getAllValues())
                .extracting(AudienceRequest.CheckRequested::noticeId)
                .containsExactlyInAnyOrder(
                        partial.getNoticeId(), silent.getNoticeId(), mixed.getNoticeId(), deferred.getNoticeId());

        var tasks = ArgumentCaptor.forClass(Runnable.class);
        verify(timer, times(4)).schedule(tasks.capture(), eq(clock.instant().plusSeconds(60)));
        tasks.getAllValues().forEach(Runnable::run);
        assertThat(OutboxEvents.ofType(jdbc, "EV-NTF-02"))
                .noneMatch(event -> event.messageKey().equals(deferred.getNoticeId()))
                .filteredOn(event -> !initial.contains(event))
                .extracting(
                        OutboxEvents.Saved::messageKey,
                        OutboxEvents.Saved::tenantId,
                        event -> event.payload().path("sourceService").asString(),
                        event -> event.payload().path("scopeKey").asString(),
                        event -> event.payload().path("requestType").asString(),
                        event -> event.payload().path("missingBatchNos").toString())
                .containsExactlyInAnyOrder(
                        tuple(partial.getNoticeId(), "001", "RENTAL", "001:CITIZEN:RIDING", "RECOVERY", "[1,3]"),
                        tuple(silent.getNoticeId(), "001", "RENTAL", "001:CITIZEN:RIDING", "CHECK", "[]"),
                        tuple(mixed.getNoticeId(), "001", "BILLING", "001:CITIZEN:PASS_HOLDER", "CHECK", "[]"));
    }

    private NoticeWriteResult.Posted rental() {
        return publish(List.of("001"), "RENTAL");
    }

    private NoticeWriteResult.Posted publish(List<String> tenants, String... sources) {
        return post.execute(PostNoticeCommand.builder()
                .noticeType("IMPORTANT")
                .title("점검")
                .body("일시 중단")
                .postedBy("poster")
                .roles(List.of("CITIZEN"))
                .tenantIds(tenants)
                .sources(List.of(sources))
                .build());
    }

    private void reply(NoticeWriteResult.Posted notice, int number, int total) {
        receive.execute(new AudienceBatch(
                notice.getNoticeId(),
                notice.getPostedAt().toInstant(),
                "RENTAL",
                "001:CITIZEN:RIDING",
                "001",
                number,
                total,
                total == 0 ? List.of() : List.of("0193d4e7-1da0-7fa4-a501-f4c7b1637201")));
    }
}
