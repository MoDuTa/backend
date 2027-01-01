package com.moduta.rental.regional.application.report;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.bike.BikeLocks;
import com.moduta.rental.regional.application.bike.InspectionRequests;
import com.moduta.rental.regional.application.bike.LockedBike;
import com.moduta.rental.regional.application.report.dto.ApplyBreakdownReportCommand;
import com.moduta.rental.regional.application.report.dto.ApplyBreakdownReportResult;
import com.moduta.rental.regional.application.request.FirstResults;
import com.moduta.rental.regional.application.request.ResultCodes;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.request.ExternalRequest;
import com.moduta.rental.regional.domain.request.ExternalRequestType;
import com.moduta.rental.regional.domain.request.RejectCode;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-25 고장 신고·미발견·위치 정정 반영(고장 신고). 이용 상태와 진행 중인 대여는 그대로 두고 점검을 요청해 새 대여를 바로 막는다. */
@Service
@RequiredArgsConstructor
public class ApplyBreakdownReport {

    private final BikeLocks bikes;
    private final FirstResults firstResults;
    private final InspectionRequests inspections;
    private final DatabaseTime databaseTime;

    /** @throws BusinessException 다른 지자체 자전거이거나, 같은 신고 번호로 다른 내용이 왔을 때 */
    @Transactional
    public ApplyBreakdownReportResult execute(ApplyBreakdownReportCommand command) {
        if (!bikes.isLocal(command.getBikeNo())) {
            throw new BusinessException(RentalErrorCode.RNT_TENANT_MISMATCH);
        }
        ExternalRequest request = ExternalRequest.of(
                ExternalRequestType.BREAKDOWN,
                command.getReportId(),
                command.getBikeNo(),
                command.getReportedAt(),
                command.getFaultType(),
                command.getReportedAt());
        Optional<LockedBike> bike = bikes.lock(command.getBikeNo());
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        Optional<ApplyBreakdownReportResult> first = firstResults.find(request, ApplyBreakdownReportResult.class);
        if (first.isPresent()) {
            return first.get();
        }
        ApplyBreakdownReportResult result = bike.map(found -> apply(command, found, now))
                .orElseGet(() ->
                        new ApplyBreakdownReportResult(command.getReportId(), RejectCode.BIKE_NOT_REGISTERED, null));
        firstResults.save(request, ResultCodes.of(result.rejectCode()), result, now);
        return result;
    }

    private ApplyBreakdownReportResult apply(ApplyBreakdownReportCommand command, LockedBike bike, OffsetDateTime now) {
        long setSeq = inspections.request(command.getBikeNo(), "BREAKDOWN_REPORT", null, command.getReportedAt(), now);
        bikes.removeFromStock(bike, now);
        return new ApplyBreakdownReportResult(command.getReportId(), null, setSeq);
    }
}
