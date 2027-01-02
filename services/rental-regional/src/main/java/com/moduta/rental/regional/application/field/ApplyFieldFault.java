package com.moduta.rental.regional.application.field;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.bike.BikeLocks;
import com.moduta.rental.regional.application.bike.InspectionRequests;
import com.moduta.rental.regional.application.bike.LockedBike;
import com.moduta.rental.regional.application.field.dto.ApplyFieldFaultCommand;
import com.moduta.rental.regional.application.field.dto.ApplyFieldFaultResult;
import com.moduta.rental.regional.application.request.FirstResults;
import com.moduta.rental.regional.application.request.ResultCodes;
import com.moduta.rental.regional.domain.request.ExternalRequest;
import com.moduta.rental.regional.domain.request.ExternalRequestType;
import com.moduta.rental.regional.domain.request.RejectCode;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-24 현장 작업 반영(작업 중 고장 발견). 이용 상태는 그대로 두고 점검을 요청한다. 대기 중이면 요청한 순간부터 빌려주지 않는다. */
@Service
@RequiredArgsConstructor
public class ApplyFieldFault {

    private final BikeLocks bikes;
    private final FirstResults firstResults;
    private final InspectionRequests inspections;
    private final DatabaseTime databaseTime;

    @Transactional
    public ApplyFieldFaultResult execute(ApplyFieldFaultCommand command) {
        ExternalRequest request = ExternalRequest.of(
                ExternalRequestType.FIELD_FAULT,
                command.getScanId(),
                command.getBikeNo(),
                command.getFoundAt(),
                command.getTaskId(),
                command.getFoundAt(),
                command.getFaultContent());
        Optional<LockedBike> bike = bikes.lock(command.getBikeNo());
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        Optional<ApplyFieldFaultResult> first = firstResults.find(request, ApplyFieldFaultResult.class);
        if (first.isPresent()) {
            return first.get();
        }
        ApplyFieldFaultResult result = bike.map(found -> apply(command, found, now))
                .orElseGet(() -> new ApplyFieldFaultResult(
                        command.getScanId(),
                        bikes.isLocal(command.getBikeNo()) ? RejectCode.BIKE_NOT_REGISTERED : RejectCode.NOT_TASK_BIKE,
                        null));
        firstResults.save(request, ResultCodes.of(result.rejectCode()), result, now);
        return result;
    }

    private ApplyFieldFaultResult apply(ApplyFieldFaultCommand command, LockedBike bike, OffsetDateTime now) {
        long setSeq = inspections.request(command.getBikeNo(), "FIELD_FAULT", null, command.getFoundAt(), now);
        bikes.removeFromStock(bike, now);
        return new ApplyFieldFaultResult(command.getScanId(), null, setSeq);
    }
}
