package com.moduta.settlement.application.monthly.dto;

import com.moduta.settlement.domain.ItemType;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-SET-01 지자체 정산 내역 조회. 한 달의 항목 종류 하나 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ItemTotalResult {
    private final ItemType itemType;
    private final long collectCount;
    private final long collectAmount;
    private final long collectCardAmount;
    private final long collectMileageAmount;
    private final long refundCount;
    private final long refundAmount;
    private final long refundCardAmount;
    private final long refundMileageAmount;
}
