package com.moduta.rental.regional.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.LocalDate;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-42 미이용 정정 목록 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListUnusedFixesResponse {
    private final String tenantId;
    private final int totalCount;

    @JsonProperty("isReconClosed")
    private final boolean reconClosed;

    private final @Nullable LocalDate reconClosedDate;
    private final List<UnusedFixResponse> items;
}
