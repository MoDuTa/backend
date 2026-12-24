package com.moduta.rental.regional.infra.event.publish.dto;

import java.time.OffsetDateTime;
import java.util.Map;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** EV-COM-01 운영 경보 요청 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class OpsAlertRequestedPayload {
    private final String alertType;
    private final String target;
    private final OffsetDateTime occurredAt;
    private final OffsetDateTime validUntil;
    private final String priority;
    private final String causeId;
    private final String businessId;
    private final Map<String, Object> params;
}
