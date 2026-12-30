package com.moduta.billing.application.arrears.dto;

import com.moduta.common.core.response.PageSlice;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-BIL-05 내 미납 내역 조회의 결과. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MyArrearsResult {
    /** 목록의 조건과 관계없는 전국 합계 */
    private final Summary summary;

    private final PageSlice<ArrearsResult, ArrearsCursor> page;

    /** 미납 상태인 건의 합계(원)와 건수 */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Summary {
        private final long unpaidTotal;
        private final long unpaidCount;
        private final Boolean isRentalRestricted;
        private final List<TenantSummary> byTenant;
    }

    /** 한 지자체의 합계(원)와 건수 */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class TenantSummary {
        private final String tenantId;

        /** 사본에 없으면 null */
        private final @Nullable String tenantName;

        private final long unpaidTotal;
        private final long unpaidCount;
    }
}
