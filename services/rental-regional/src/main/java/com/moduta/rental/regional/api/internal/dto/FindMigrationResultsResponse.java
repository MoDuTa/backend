package com.moduta.rental.regional.api.internal.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-45 이관 대여 저장 결과 조회 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class FindMigrationResultsResponse {
    private final List<Item> items;

    /** 반영 요청 번호 하나의 결과 */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Item {
        private final String reflectRequestId;
        private final String outcome;
        private final @Nullable String rejectReason;
        private final @Nullable String historyId;
        private final @Nullable String firstReflectRequestId;
        private final @Nullable MigratedRentalResponse saved;
    }
}
