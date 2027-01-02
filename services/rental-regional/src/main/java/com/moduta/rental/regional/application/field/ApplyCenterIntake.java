package com.moduta.rental.regional.application.field;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.bike.BikeLocks;
import com.moduta.rental.regional.application.bike.LockedBike;
import com.moduta.rental.regional.application.field.dto.ApplyCenterIntakeCommand;
import com.moduta.rental.regional.application.field.dto.ApplyCenterIntakeResult;
import com.moduta.rental.regional.application.request.FirstResults;
import com.moduta.rental.regional.application.request.ResultCodes;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.bike.UsageCause;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.request.ExternalRequest;
import com.moduta.rental.regional.domain.request.ExternalRequestType;
import com.moduta.rental.regional.domain.request.RejectCode;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-24 현장 작업 반영(정비센터 입고). 센터에 있는 미배치 자전거는 점검이 걸렸을 때만 정비 중으로 바꾼다(D-RNT-121). */
@Service
@RequiredArgsConstructor
public class ApplyCenterIntake {

    private final BikeLocks bikes;
    private final FirstResults firstResults;
    private final BikeUsageRepository usages;
    private final DatabaseTime databaseTime;

    @Transactional
    public ApplyCenterIntakeResult execute(ApplyCenterIntakeCommand command) {
        ExternalRequest request = ExternalRequest.of(
                ExternalRequestType.INBOUND,
                command.getIntakeId(),
                command.getBikeNo(),
                command.getIntakeAt(),
                command.getCenterId(),
                command.getIntakeAt());
        Optional<LockedBike> bike = bikes.lock(command.getBikeNo());
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        Optional<ApplyCenterIntakeResult> first = firstResults.find(request, ApplyCenterIntakeResult.class);
        if (first.isPresent()) {
            return first.get();
        }
        ApplyCenterIntakeResult result = bike.map(found -> apply(command, found, now))
                .orElseGet(() -> new ApplyCenterIntakeResult(
                        command.getIntakeId(),
                        bikes.isLocal(command.getBikeNo()) ? RejectCode.BIKE_NOT_REGISTERED : RejectCode.NOT_TASK_BIKE,
                        null));
        firstResults.save(request, ResultCodes.of(result.rejectCode()), result, now);
        return result;
    }

    private ApplyCenterIntakeResult apply(ApplyCenterIntakeCommand command, LockedBike bike, OffsetDateTime now) {
        UsageStatus status = bike.usage().status();
        if (status != UsageStatus.IN_TRANSIT && !(status == UsageStatus.UNPLACED && bike.isInspection())) {
            return new ApplyCenterIntakeResult(command.getIntakeId(), RejectCode.STATE_MISMATCH, status);
        }
        usages.move(bike.usage(), UsageStatus.IN_REPAIR, null, UsageCause.CENTER_INTAKE, command.getIntakeId(), now);
        return new ApplyCenterIntakeResult(command.getIntakeId(), null, UsageStatus.IN_REPAIR);
    }
}
