package com.moduta.rental.central.infra.event.consume.dto;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** EV-ACC-03 탈퇴 취소 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class WithdrawalCanceledPayload {
    private @Nullable String userId;
    private @Nullable String withdrawalRequestId;
}
