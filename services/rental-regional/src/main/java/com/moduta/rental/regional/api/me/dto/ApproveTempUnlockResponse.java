package com.moduta.rental.regional.api.me.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-RNT-08 임시잠금 해제 승인 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ApproveTempUnlockResponse {

    private final String unlockRequestId;
    private final SignedTextResponse permit;
    private final String sessionKey;
    private final OffsetDateTime deliverBy;
    private final OffsetDateTime attemptDeadlineAt;
}
