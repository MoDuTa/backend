package com.moduta.rental.regional.api.me.dto;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-01 대여 사전 조회 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class IssueRentTicketResponse {

    private final String result;
    private final @Nullable String rentRequestId;
    private final OffsetDateTime attemptDeadlineAt;
    private final SignedTextResponse permitToken;
    private final List<String> devicePublicKeys;
    private final @Nullable String passId;
    private final @Nullable Integer rideMinutes;
    private final String returnableTenantId;
}
