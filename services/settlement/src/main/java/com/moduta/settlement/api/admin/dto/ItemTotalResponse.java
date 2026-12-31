package com.moduta.settlement.api.admin.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-SET-01 지자체 월 정산의 항목 종류별 내역 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ItemTotalResponse {
    private final String itemType;
    private final long collectCount;
    private final String collectAmount;
    private final String collectCardAmount;
    private final String collectMileageAmount;
    private final long refundCount;
    private final String refundAmount;
    private final String refundCardAmount;
    private final String refundMileageAmount;
}
