package com.moduta.rental.regional.api.me.dto;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-RNT-07 임시잠금 해제 시도권 발급 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class IssueTempUnlockTicketResponse {

    private final String unlockRequestId;
    private final SignedTextResponse permitToken;
    private final List<String> devicePublicKeys;
    private final OffsetDateTime attemptDeadlineAt;
}
