package com.moduta.notification.application.audience;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.*;
import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** F-NTF-05 공지 게시·열람·삭제 P1. EV-NTF-02의 최초 요청과 누락 복구가 같은 범위를 사용한다. */
public record AudienceRequest(
        String noticeId,
        OffsetDateTime postedAt,
        String sourceService,
        String scopeKey,
        @Nullable String tenantId,
        String role,
        String requestType,
        List<Integer> missingBatchNos,
        OffsetDateTime validUntil) {
    private static final EventType<AudienceRequest> TYPE = new EventType<>("EV-NTF-02", 1, AudienceRequest.class);

    public void enqueue(Outbox outbox, OffsetDateTime occurredAt) {
        // #796 게시 시점의 지역 목록을 합의하기 전에는 전국 Rental 요청을 내보내지 않는다.
        if ("RENTAL".equals(sourceService) && tenantId == null) return;
        var event = OutboxEvent.of(TYPE, "notice-audience-requested", noticeId, this)
                .withOccurredAt(occurredAt.toInstant());
        outbox.add(tenantId == null ? event : event.withTenant(new TenantId(tenantId)));
    }

    public record CheckRequested(String noticeId, OffsetDateTime now, OffsetDateTime until) {}
}
