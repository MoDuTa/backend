package com.moduta.billing.api.internal.mapper;

import com.moduta.billing.api.internal.dto.CheckRentalEligibilityResponse;
import com.moduta.billing.api.internal.dto.GetPassUsageResponse;
import com.moduta.billing.api.internal.dto.MarkPassUsageRequest;
import com.moduta.billing.api.internal.dto.MarkPassUsageResponse;
import com.moduta.billing.application.pass.dto.MarkPassUsageCommand;
import com.moduta.billing.application.pass.dto.PassUsageResult;
import com.moduta.billing.application.pass.dto.RentalEligibilityResult;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-BIL-20~22의 요청과 응답. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface InternalPassApiMapper {

    CheckRentalEligibilityResponse toResponse(RentalEligibilityResult result);

    MarkPassUsageCommand toCommand(MarkPassUsageRequest request);

    MarkPassUsageResponse toMarkResponse(PassUsageResult result);

    GetPassUsageResponse toGetResponse(PassUsageResult result);

    /** DB에서 읽은 시각은 UTC다. 공통 규격대로 한국 시간대로 답한다. */
    default OffsetDateTime toKoreanTime(OffsetDateTime time) {
        return time.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }
}
