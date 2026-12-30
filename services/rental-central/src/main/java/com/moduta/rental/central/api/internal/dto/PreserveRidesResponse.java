package com.moduta.rental.central.api.internal.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-RNT-52 철거 전 상세 보존 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PreserveRidesResponse {
    private final int receivedCount;
    private final int createdCount;
    private final int mergedCount;
    private final List<String> unlinkedIds;
}
