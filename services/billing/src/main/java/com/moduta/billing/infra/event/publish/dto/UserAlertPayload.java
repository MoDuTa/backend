package com.moduta.billing.infra.event.publish.dto;

import java.time.OffsetDateTime;
import java.util.Map;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** EV-BIL-03 알림 요청. 시민 알림의 필드다. 청구 운영 담당자 알림은 {@link OperatorAlertPayload}다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class UserAlertPayload {
    private final String alertType;
    private final String target;
    private final String targetUserId;
    private final OffsetDateTime occurredAt;
    private final OffsetDateTime validUntil;
    private final String priority;
    private final String causeId;
    private final String businessId;
    private final Map<String, ?> params;
}
