package com.moduta.rental.regional.infra.event.consume.dto;

import com.moduta.rental.regional.domain.rental.ChargeResult;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** EV-BIL-01 요금 처리 결과. 쓰는 필드만 둔다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ChargeProcessedPayload {
    private @Nullable String rentalId;
    private @Nullable Integer revision;
    private @Nullable ChargeResult result;
    private @Nullable String rejectReason;
    private @Nullable OffsetDateTime processedAt;
}
