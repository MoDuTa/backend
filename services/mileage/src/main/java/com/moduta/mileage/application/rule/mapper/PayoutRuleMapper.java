package com.moduta.mileage.application.rule.mapper;

import com.moduta.mileage.application.rule.dto.PayoutRuleResult;
import com.moduta.mileage.domain.rule.PayoutRule;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueMappingStrategy;

/** F-MIL-01 지급 기준 도메인 → 애플리케이션 매퍼. */
@Mapper(nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface PayoutRuleMapper {

    PayoutRuleResult toResult(PayoutRule rule);

    List<PayoutRuleResult> toResults(List<PayoutRule> rules);
}
