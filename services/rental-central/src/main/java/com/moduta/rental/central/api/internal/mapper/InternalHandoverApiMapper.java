package com.moduta.rental.central.api.internal.mapper;

import com.moduta.rental.central.api.internal.dto.GetHandoverVerificationResponse;
import com.moduta.rental.central.api.internal.dto.HandoverQueryResultsResponse;
import com.moduta.rental.central.api.internal.dto.HandoverQueryResultsResponse.RoleResultResponse;
import com.moduta.rental.central.api.internal.dto.PreserveRidesRequest;
import com.moduta.rental.central.api.internal.dto.PreserveRidesResponse;
import com.moduta.rental.central.api.internal.dto.RecordHandoverVerificationRequest;
import com.moduta.rental.central.api.internal.dto.RecordHandoverVerificationResponse;
import com.moduta.rental.central.api.internal.dto.SwitchHandoverRequest;
import com.moduta.rental.central.api.internal.dto.SwitchHandoverResponse;
import com.moduta.rental.central.application.history.dto.GetHandoverVerificationResult;
import com.moduta.rental.central.application.history.dto.PreserveRidesCommand;
import com.moduta.rental.central.application.history.dto.PreserveRidesResult;
import com.moduta.rental.central.application.history.dto.RecordHandoverVerificationCommand;
import com.moduta.rental.central.application.history.dto.RecordHandoverVerificationResult;
import com.moduta.rental.central.application.history.dto.SwitchHandoverCommand;
import com.moduta.rental.central.domain.handover.HandoverComparison;
import com.moduta.rental.central.domain.handover.HandoverQueryResults;
import com.moduta.rental.central.domain.handover.HandoverQueryResults.RoleResult;
import com.moduta.rental.central.domain.handover.HandoverRound;
import com.moduta.rental.central.domain.handover.HandoverVerification;
import com.moduta.rental.central.domain.handover.SourceRide;
import com.moduta.rental.central.domain.history.PreservedRide;
import com.moduta.rental.central.domain.history.RemainingRides;
import com.moduta.rental.central.domain.history.RideFeeRevision;
import com.moduta.rental.central.domain.history.RideReport;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-RNT-52~55의 요청과 응답 */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface InternalHandoverApiMapper {

    PreserveRidesCommand toCommand(String prevTenantId, PreserveRidesRequest request);

    PreservedRide toRide(PreserveRidesRequest.Ride ride);

    /** 필수 값은 요청의 검증이 먼저 확인한다. */
    default List<PreservedRide> toRides(@Nullable List<PreserveRidesRequest.Ride> rides) {
        return Objects.requireNonNull(rides).stream().map(this::toRide).toList();
    }

    default List<RideFeeRevision> toFees(@Nullable List<PreserveRidesRequest.Fee> fees) {
        return Objects.requireNonNull(fees).stream().map(this::toFee).toList();
    }

    default List<RideReport> toReports(@Nullable List<PreserveRidesRequest.Report> reports) {
        return Objects.requireNonNull(reports).stream().map(this::toReport).toList();
    }

    default RideFeeRevision toFee(PreserveRidesRequest.Fee fee) {
        return new RideFeeRevision(
                Objects.requireNonNull(fee.getRevision()),
                Objects.requireNonNull(fee.getAmount()),
                Objects.requireNonNull(fee.getEndReason()),
                Objects.requireNonNull(fee.getEndedAt()),
                fee.getCorrectionCause(),
                Objects.requireNonNull(fee.getConfirmedAt()),
                fee.getBillingResult());
    }

    default RideReport toReport(PreserveRidesRequest.Report report) {
        return new RideReport(
                Objects.requireNonNull(report.getReportId()),
                Objects.requireNonNull(report.getReportType()),
                Objects.requireNonNull(report.getReportedAt()),
                Objects.requireNonNull(report.getStatus()),
                report.getResolution(),
                report.getResolvedAt());
    }

    PreserveRidesResponse toResponse(PreserveRidesResult result);

    @Mapping(
            target = "round",
            expression = "java(toRound(prevTenantId, request.getEndAppliedNo(), request.getVerifyRound()))")
    RecordHandoverVerificationCommand toCommand(String prevTenantId, RecordHandoverVerificationRequest request);

    default List<SourceRide> toSources(@Nullable List<RecordHandoverVerificationRequest.Source> sources) {
        return Objects.requireNonNull(sources).stream().map(this::toSource).toList();
    }

    default SourceRide toSource(RecordHandoverVerificationRequest.Source source) {
        return new SourceRide(
                Objects.requireNonNull(source.getRideId()), Objects.requireNonNull(source.getFeeRevision()));
    }

    default RecordHandoverVerificationResponse toResponse(RecordHandoverVerificationResult result) {
        RecordHandoverVerificationResponse.RecordHandoverVerificationResponseBuilder response =
                RecordHandoverVerificationResponse.builder()
                        .verifyRound(result.verifyRound())
                        .sourceCount(result.sourceCount());
        HandoverVerification verification = result.verification();
        if (verification != null) {
            response.receivedCount(verification.receivedCount())
                    .missingCount(verification.missingCount())
                    .mismatchCount(verification.mismatchCount())
                    .queryResults(toResponse(verification.queryResults()))
                    .passed(verification.isPassed())
                    .verifiedAt(toKoreanTime(verification.verifiedAt()));
        }
        HandoverComparison comparison = result.comparison();
        if (comparison != null) {
            response.missingIds(comparison.missingIds()).mismatchIds(comparison.mismatchIds());
        }
        return response.build();
    }

    @Mapping(
            target = "round",
            expression = "java(toRound(prevTenantId, request.getEndAppliedNo(), request.getVerifyRound()))")
    SwitchHandoverCommand toCommand(String prevTenantId, SwitchHandoverRequest request);

    @Mapping(target = "switched", expression = "java(verification.switchedAt() != null)")
    SwitchHandoverResponse toSwitchResponse(String prevTenantId, HandoverVerification verification);

    HandoverQueryResultsResponse toResponse(HandoverQueryResults results);

    default HandoverRound toRound(String prevTenantId, @Nullable Long endAppliedNo, @Nullable Integer verifyRound) {
        return new HandoverRound(
                prevTenantId, Objects.requireNonNull(endAppliedNo), Objects.requireNonNull(verifyRound));
    }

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
