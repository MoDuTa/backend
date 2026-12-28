package com.moduta.report.api.internal.mapper;

import com.moduta.report.api.internal.dto.CleanupCheckResponse;
import com.moduta.report.api.internal.dto.RecoveryEligibilityResponse;
import com.moduta.report.api.internal.dto.RecoveryTargetResponse;
import com.moduta.report.application.recovery.dto.RecoveryEligibilityResult;
import com.moduta.report.application.recovery.dto.RecoveryTargetResult;
import com.moduta.report.application.tenant.dto.CleanupCheckResult;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueMappingStrategy;

/** API-RPT-13~15 내부 조회 API 매퍼. */
@Mapper(nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface InternalReportApiMapper {

    ZoneOffset KST = ZoneOffset.ofHours(9);

    RecoveryTargetResponse toRecoveryTargetResponse(RecoveryTargetResult result);

    List<RecoveryTargetResponse> toRecoveryTargetResponses(List<RecoveryTargetResult> results);

    RecoveryEligibilityResponse toRecoveryEligibilityResponse(RecoveryEligibilityResult result);

    CleanupCheckResponse toCleanupCheckResponse(CleanupCheckResult result);

    default OffsetDateTime toKst(Instant instant) {
        return instant.atOffset(KST);
    }
}
