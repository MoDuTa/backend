package com.moduta.mileage.api.central.dto;

import com.moduta.common.core.response.PageResponse;
import java.util.List;

/** API-MIL-01 현재 유효 지급 기준과 변경 이력 페이지 응답. */
public record PayoutRulesResponse(Data data, PageResponse.Page page) {

    public record Data(PayoutRuleResponse current, List<PayoutRuleResponse> history) {}
}
