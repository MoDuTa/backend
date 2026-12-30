package com.moduta.rental.regional.api.admin.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-RNT-19 이상 건 확인 후 닫기 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class CloseAnomalyResponse {
    private final String anomalyId;
    private final String status;
    private final String closedBy;
    private final OffsetDateTime closedAt;
}
