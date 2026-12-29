package com.moduta.mileage.api.internal.dto;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-MIL-14 이관 저장 결과 조회 응답. */
@Getter
@Builder
public class QueryMigrationResultsResponse {

    private final String requestType;
    private final List<ResultItem> results;

    @Getter
    @Builder
    public static class ResultItem {

        private final String requestId;
        private final String result;
        private final @Nullable String rejectReason;
        private final @Nullable String linkedRequestId;
        private final @Nullable String migrationId;
        private final @Nullable String adjustmentId;
        private final @Nullable OffsetDateTime decidedAt;
        private final @Nullable StoreMigrationResponse stored;
        private final @Nullable AdjustMigrationResponse adjustment;
    }
}
