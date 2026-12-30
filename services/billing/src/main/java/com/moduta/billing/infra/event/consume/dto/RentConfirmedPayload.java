package com.moduta.billing.infra.event.consume.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** EV-RNT-01 대여 확정. 쓰는 필드만 둔다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RentConfirmedPayload {
    private @Nullable String rentalId;
    private @Nullable String rentRequestId;
    private @Nullable String userId;
    private @Nullable String passId;
    private @Nullable OffsetDateTime startedAt;
}
