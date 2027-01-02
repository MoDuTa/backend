package com.moduta.rental.regional.api.internal.mapper;

import com.moduta.rental.regional.api.internal.dto.ApplyReturnFailReportRequest;
import com.moduta.rental.regional.api.internal.dto.ApplyReturnFailReportResponse;
import com.moduta.rental.regional.api.internal.dto.ApplyTheftReportRequest;
import com.moduta.rental.regional.api.internal.dto.ApplyTheftReportResponse;
import com.moduta.rental.regional.api.internal.dto.ApplyUnlockFailReportRequest;
import com.moduta.rental.regional.api.internal.dto.ApplyUnlockFailReportResponse;
import com.moduta.rental.regional.api.internal.dto.ResolveUserReportRequest;
import com.moduta.rental.regional.api.internal.dto.ResolveUserReportResponse;
import com.moduta.rental.regional.application.report.dto.ApplyReturnFailReportCommand;
import com.moduta.rental.regional.application.report.dto.ApplyTheftReportCommand;
import com.moduta.rental.regional.application.report.dto.ApplyTheftReportResult;
import com.moduta.rental.regional.application.report.dto.ApplyUnlockFailReportCommand;
import com.moduta.rental.regional.application.report.dto.RentalChange.FeeState;
import com.moduta.rental.regional.application.report.dto.ReportIntakeResult;
import com.moduta.rental.regional.application.report.dto.ResolveUserReportCommand;
import com.moduta.rental.regional.application.report.dto.ResolveUserReportResult;
import com.moduta.rental.regional.domain.device.Position;
import com.moduta.rental.regional.domain.permit.SignedText;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-RNT-28~31의 요청과 응답 */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface InternalUserReportApiMapper {

    @Mapping(target = "position", expression = "java(toPosition(request.getLatitude(), request.getLongitude()))")
    ApplyUnlockFailReportCommand toCommand(ApplyUnlockFailReportRequest request);

    @Mapping(target = "position", expression = "java(toGivenPosition(request))")
    ApplyReturnFailReportCommand toCommand(ApplyReturnFailReportRequest request);

    ResolveUserReportCommand toCommand(String reportId, ResolveUserReportRequest request);

    ApplyTheftReportCommand toCommand(ApplyTheftReportRequest request);

    @Mapping(target = "result", source = "outcome")
    @Mapping(target = "finalResult", constant = "true")
    @Mapping(target = "canRentOther", expression = "java(result.outcome() == ReportIntakeResult.Outcome.SLOT_RELEASED)")
    @Mapping(target = "theftHold", source = "isTheftHold")
    @Mapping(target = "releaseLimited", source = "isReleaseLimited")
    @Mapping(target = "ridingAtReport", source = "isRidingAtReport")
    ApplyUnlockFailReportResponse toUnlockFailResponse(ReportIntakeResult result);

    @Mapping(target = "result", source = "outcome")
    @Mapping(target = "finalResult", constant = "true")
    @Mapping(target = "theftHold", source = "isTheftHold")
    @Mapping(target = "ridingAtReport", source = "isRidingAtReport")
    ApplyReturnFailReportResponse toReturnFailResponse(ReportIntakeResult result);

    @Mapping(target = "result", source = "outcome")
    @Mapping(target = "finalResult", constant = "true")
    ResolveUserReportResponse toResponse(ResolveUserReportResult result);

    @Mapping(target = "feeChanged", source = "isFeeChanged")
    ResolveUserReportResponse.FeeStateResponse toResponse(FeeState fee);

    @Mapping(target = "result", expression = "java(toResultCode(result))")
    @Mapping(target = "finalResult", constant = "true")
    ApplyTheftReportResponse toResponse(ApplyTheftReportResult result);

    /** 위도와 경도는 함께 있거나 함께 없다. 요청이 먼저 확인한다. */
    default @Nullable Position toPosition(@Nullable BigDecimal latitude, @Nullable BigDecimal longitude) {
        return latitude == null || longitude == null ? null : new Position(latitude, longitude);
    }

    /** 반납 확인 실패에는 위치가 반드시 있다. 요청이 먼저 확인한다. */
    default Position toGivenPosition(ApplyReturnFailReportRequest request) {
        return new Position(
                Objects.requireNonNull(request.getLatitude()), Objects.requireNonNull(request.getLongitude()));
    }

    /** 값이 하나라도 빠진 증거는 확인할 수 없으므로 빈 값으로 넘겨 버리게 한다. 같은 신고가 다시 올 때의 대조에는 받은 대로 들어간다. */
    default @Nullable SignedText toEvidence(ApplyReturnFailReportRequest.@Nullable EvidenceRequest evidence) {
        return evidence == null
                ? null
                : new SignedText(
                        Objects.requireNonNullElse(evidence.getSignedPayload(), ""),
                        Objects.requireNonNullElse(evidence.getSignature(), ""));
    }

    default String toResultCode(ApplyTheftReportResult result) {
        if (result.rejectCode() != null) {
            return "REJECTED";
        }
        return result.isCorrection() ? "CORRECTED" : "ENDED";
    }

    /** DB에서 읽은 시각을 한국 시간대로 적는다(API 명세서 1.2). */
    default OffsetDateTime toKoreanTime(OffsetDateTime time) {
        return time.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }
}
