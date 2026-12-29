package com.moduta.prediction.infra.event.consume.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** EV-RNT-01 대여 확정. 쓰는 필드만 둔다. 회원 번호는 읽지 않는다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RentConfirmedPayload {
    private @Nullable String rentalId;
    private @Nullable String rentStationId;
    private @Nullable OffsetDateTime startedAt;
}
