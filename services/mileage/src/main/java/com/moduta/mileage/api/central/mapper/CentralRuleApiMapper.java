package com.moduta.mileage.api.central.mapper;

import com.moduta.mileage.api.central.dto.PayoutRuleResponse;
import com.moduta.mileage.api.central.dto.UpdatePayoutRuleRequest;
import com.moduta.mileage.application.rule.dto.PayoutRuleResult;
import com.moduta.mileage.application.rule.dto.UpdatePayoutRuleCommand;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueMappingStrategy;

/** API-MIL-01·02 마일리지 지급 기준 API 매퍼. */
@Mapper(nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface CentralRuleApiMapper {

    ZoneOffset KST = ZoneOffset.ofHours(9);

    PayoutRuleResponse toResponse(PayoutRuleResult result);

    List<PayoutRuleResponse> toResponses(List<PayoutRuleResult> results);

    UpdatePayoutRuleCommand toCommand(UpdatePayoutRuleRequest request);

    default OffsetDateTime toKst(Instant instant) {
        return instant.atOffset(KST);
    }
}
