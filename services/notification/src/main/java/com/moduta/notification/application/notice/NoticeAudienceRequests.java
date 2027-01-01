package com.moduta.notification.application.notice;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.*;
import java.time.OffsetDateTime;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-NTF-05 공지 게시·열람·삭제 P1. EV-NTF-02 중요 공지 대상 요청(제안) */
@Component
@RequiredArgsConstructor
class NoticeAudienceRequests {
    private static final EventType<Payload> REQUEST = new EventType<>("EV-NTF-02", 1, Payload.class);
    private final JdbcClient jdbc;
    private final Outbox outbox;

    private record Payload(
            String noticeId,
            OffsetDateTime postedAt,
            String sourceService,
            String scopeKey,
            @Nullable String tenantId,
            String role,
            String requestType,
            List<Integer> missingBatchNos,
            OffsetDateTime validUntil) {}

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
    }

    private record Scope(String service, String role, String condition) {}

    private void save(String id, OffsetDateTime postedAt, OffsetDateTime until, Scope scope, @Nullable String region) {
        String key = (region == null ? "ALL" : region) + ":" + scope.role() + ":" + scope.condition();
        jdbc.sql("""
            INSERT INTO audience_source(notice_id,source_service,scope_key,tenant_id)
            VALUES (?,?,?,?)
            """).params(id, scope.service(), key).param(region).update();
        var payload = new Payload(id, postedAt, scope.service(), key, region, scope.role(), "FIRST", List.of(), until);
        var event = OutboxEvent.of(REQUEST, "notice-audience-requested", id, payload)
                .withOccurredAt(postedAt.toInstant());
        outbox.add(region == null ? event : event.withTenant(new TenantId(region)));
    }
}
