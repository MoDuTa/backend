package com.moduta.settlement.domain.monthly;

import java.time.LocalDate;

/** 월 정산 목록에서 한 쪽이 끝난 자리 */
public record MonthlySettlementPosition(LocalDate month, String tenantId) {

    /** 커서는 서명하지 않아 값이 빠진 채로 올 수 있다. 여기서 막으면 커서를 푸는 쪽이 잘못된 커서로 거절한다. */
    public MonthlySettlementPosition {
        if (month == null || tenantId == null) {
            throw new IllegalArgumentException("목록에서 이어 받을 자리에 정산월이나 지자체가 없습니다");
        }
    }
}
