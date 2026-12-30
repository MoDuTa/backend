package com.moduta.rental.central.api.internal.mapper;

import com.moduta.rental.central.api.internal.dto.GetHandoverVerificationResponse;
import com.moduta.rental.central.api.internal.dto.HandoverQueryResultsResponse.RoleResultResponse;
import com.moduta.rental.central.application.history.dto.GetHandoverVerificationResult;
import com.moduta.rental.central.domain.history.HandoverQueryResults.RoleResult;
import com.moduta.rental.central.domain.history.HandoverVerification;
import com.moduta.rental.central.domain.history.RemainingRides;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-RNT-55의 응답 */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface InternalHandoverApiMapper {

    default GetHandoverVerificationResponse toResponse(GetHandoverVerificationResult result) {
        HandoverVerification verification = result.verification();
        RemainingRides remaining = result.remaining();
        if (verification == null || remaining == null) {
            return GetHandoverVerificationResponse.builder()
                    .prevTenantId(result.prevTenantId())
                    .build();
        }
        return toResponse(result.prevTenantId(), verification, remaining);
    }

    @Mapping(target = "switched", expression = "java(verification.switchedAt() != null)")
    @Mapping(target = "passed", source = "verification.isPassed")
    GetHandoverVerificationResponse toResponse(
            String prevTenantId, HandoverVerification verification, RemainingRides remaining);

    @Mapping(target = "success", source = "isSuccess")
    RoleResultResponse toResponse(RoleResult result);

    /** DB에서 읽은 시각을 한국 시간대로 적는다(API 명세서 1.2). */
    default OffsetDateTime toKoreanTime(OffsetDateTime time) {
        return time.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }
}
