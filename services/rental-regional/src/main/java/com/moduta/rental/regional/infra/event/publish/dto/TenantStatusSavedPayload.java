package com.moduta.rental.regional.infra.event.publish.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** EV-RNT-13 지자체 상태 저장 회신 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class TenantStatusSavedPayload {
    private final long savedChangeNo;
    private final OffsetDateTime savedAt;
}
