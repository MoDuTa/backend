package com.moduta.rental.regional.api.me.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-RNT-02 허가 토큰 다시 받기 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ReissuePermitTokenResponse {

    private final String rentRequestId;
    private final int issueNo;
    private final SignedTextResponse permitToken;
    private final OffsetDateTime attemptDeadlineAt;
}
