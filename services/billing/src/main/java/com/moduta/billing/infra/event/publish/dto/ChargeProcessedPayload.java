package com.moduta.billing.infra.event.publish.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** EV-BIL-01 요금 처리 결과 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ChargeProcessedPayload {
    private final String rentalId;
    private final long revision;
    private final String userId;
    private final String result;

    /** 최종 거절에만 있다 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private final @Nullable String rejectReason;

    private final int amount;
    private final OffsetDateTime processedAt;
}
