package com.moduta.billing.infra.event.publish.dto;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** EV-BIL-03 알림 요청. 청구 운영 담당자 알림의 필드다. 시민 알림은 {@link UserAlertPayload}다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class OperatorAlertPayload {
    private final String alertType;
    private final String target;
    private final List<String> targetRoles;
    private final @Nullable String targetTenantId;
    private final @Nullable String assigneeId;
    private final @Nullable Long assigneeVersion;
    private final long assignSeq;
    private final @Nullable String assignAction;
    private final @Nullable String previousAssigneeId;
    private final OffsetDateTime occurredAt;
    private final OffsetDateTime validUntil;
    private final String priority;
    private final String causeId;
    private final String businessId;
    private final Map<String, ?> params;
}
