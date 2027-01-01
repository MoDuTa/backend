package com.moduta.notification.application.notice;

import com.moduta.common.event.outbox.Outbox;
import com.moduta.notification.application.audience.AudienceRequest;
import java.time.OffsetDateTime;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-NTF-05 공지 게시·열람·삭제 P1. EV-NTF-02 중요 공지 대상 요청(제안) */
@Component
@RequiredArgsConstructor
class NoticeAudienceRequests {
    private final ApplicationEventPublisher events;
    private final JdbcClient jdbc;
    private final Outbox outbox;

    void add(
            String id,
            OffsetDateTime postedAt,
            OffsetDateTime until,
            List<String> regions,
            List<String> roles,
            List<String> sources) {
        List<Scope> scopes = new ArrayList<>();
        if (roles.contains("CITIZEN")) {
            for (String service : sources) {
                scopes.add(new Scope(
                        service,
                        "CITIZEN",
                        switch (service) {
                            case "RENTAL" -> "RIDING";
                            case "BILLING" -> "PASS_HOLDER";
                            default -> throw new IllegalArgumentException("시민 대상 서비스");
                        }));
            }
        }
        // 작업을 지정할 수 없는 게시 요청은 소속 기사만 요청한다.
        if (roles.contains("DRIVER")) scopes.add(new Scope("ACCOUNT", "DRIVER", "AFFILIATED"));
        for (Scope scope : scopes) {
            if (regions.isEmpty()) save(id, postedAt, until, scope, null);
            for (String region : regions) save(id, postedAt, until, scope, region);
        }
        events.publishEvent(new AudienceRequest.CheckRequested(id, postedAt, until));
    }

    private record Scope(String service, String role, String condition) {}

    private void save(String id, OffsetDateTime postedAt, OffsetDateTime until, Scope scope, @Nullable String region) {
        String key = (region == null ? "ALL" : region) + ":" + scope.role() + ":" + scope.condition();
        jdbc.sql("""
            INSERT INTO audience_source(notice_id,source_service,scope_key,tenant_id)
            VALUES (?,?,?,?)
            """).params(id, scope.service(), key).param(region).update();
        new AudienceRequest(id, postedAt, scope.service(), key, region, scope.role(), "FIRST", List.of(), until)
                .enqueue(outbox, postedAt);
    }
}
