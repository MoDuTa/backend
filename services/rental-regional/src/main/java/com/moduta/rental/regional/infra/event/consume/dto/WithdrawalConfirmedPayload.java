package com.moduta.rental.regional.infra.event.consume.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** EV-ACC-04 탈퇴 확정. 쓰는 필드만 둔다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class WithdrawalConfirmedPayload {
    private @Nullable String userId;
    private @Nullable String withdrawalRequestId;
    private @Nullable OffsetDateTime confirmedAt;
}
