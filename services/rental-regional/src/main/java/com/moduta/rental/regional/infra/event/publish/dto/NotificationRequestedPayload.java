package com.moduta.rental.regional.infra.event.publish.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** EV-RNT-07 알림 요청. 이용자 알림이면 {@code targetUserId}만, 관리자 알림이면 지자체와 역할만 있다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class NotificationRequestedPayload {
    private final String alertType;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private final @Nullable String targetUserId;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private final @Nullable String targetTenantId;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private final @Nullable List<String> targetRoles;

    private final OffsetDateTime occurredAt;
    private final OffsetDateTime validUntil;
    private final String priority;
    private final String causeId;
    private final String businessId;
    private final Map<String, @Nullable Object> params;
}
