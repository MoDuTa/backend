package com.moduta.mileage.api.central;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.mileage.api.central.dto.PayoutRuleResponse;
import com.moduta.mileage.api.central.dto.PayoutRulesResponse;
import com.moduta.mileage.api.central.dto.UpdatePayoutRuleRequest;
import com.moduta.mileage.api.central.mapper.CentralRuleApiMapper;
import com.moduta.mileage.application.rule.GetPayoutRules;
import com.moduta.mileage.application.rule.UpdatePayoutRule;
import com.moduta.mileage.application.rule.dto.PayoutRuleListResult;
import com.moduta.mileage.application.rule.dto.PayoutRuleResult;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** API-MIL-01·02 중앙 마일리지 지급 기준 컨트롤러. */
@RestController
@RequestMapping("/central/mileage/rules")
@RequiredArgsConstructor
public class CentralPayoutRuleController {

    private final GetPayoutRules getPayoutRules;
    private final UpdatePayoutRule updatePayoutRule;
    private final CentralRuleApiMapper mapper;

    /** API-MIL-01 지급 기준과 이력 조회. */
    @GetMapping
    public PayoutRulesResponse getPayoutRules(
            CurrentUser actor,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(required = false) @Nullable Integer size) {
        PayoutRuleListResult result = getPayoutRules.execute(actor, cursor, size);
        return new PayoutRulesResponse(
                new PayoutRulesResponse.Data(
                        mapper.toResponse(result.getCurrent()), mapper.toResponses(result.getHistory())),
                new PageResponse.Page(result.getNextCursor(), result.getSize()));
    }

    /** API-MIL-02 지급 기준 설정. */
    @PutMapping
    public ApiResponse<PayoutRuleResponse> updatePayoutRule(
            CurrentUser actor, @RequestBody UpdatePayoutRuleRequest request) {
        PayoutRuleResult result = updatePayoutRule.execute(actor, mapper.toCommand(request));
        return ApiResponse.of(mapper.toResponse(result));
    }
}
