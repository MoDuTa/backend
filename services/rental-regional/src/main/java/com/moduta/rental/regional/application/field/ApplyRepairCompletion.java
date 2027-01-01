package com.moduta.rental.regional.application.field;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.bike.BikeLocks;
import com.moduta.rental.regional.application.bike.LockedBike;
import com.moduta.rental.regional.application.field.dto.ApplyRepairCompletionCommand;
import com.moduta.rental.regional.application.field.dto.ApplyRepairCompletionResult;
import com.moduta.rental.regional.application.request.FirstResults;
import com.moduta.rental.regional.application.request.ResultCodes;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.bike.UsageCause;
import com.moduta.rental.regional.domain.bike.UsageRestrictionRepository;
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

/**
 * F-RNT-24 현장 작업 반영(센터 정비 완료). bike의 변경이 사본에 다 반영됐을 때만 미배치로 바꾼다.
 *
 * <p>아직 반영되지 않아 거절한 것은 저장하지 않는다. bike가 같은 정비 번호로 다시 부르면 그때 상태로 판정한다(E4, D-RNT-159).
 */
@Service
@RequiredArgsConstructor
public class ApplyRepairCompletion {

    private final BikeLocks bikes;
    private final FirstResults firstResults;
    private final BikeUsageRepository usages;
    private final UsageRestrictionRepository restrictions;
    private final DatabaseTime databaseTime;

    @Transactional
    public ApplyRepairCompletionResult execute(ApplyRepairCompletionCommand command) {
        ExternalRequest request = ExternalRequest.of(
                ExternalRequestType.REPAIR_DONE,
                command.getRepairNo(),
                command.getBikeNo(),
                null,
                command.getBikeVersion());
        Optional<LockedBike> bike = bikes.lock(command.getBikeNo());
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        Optional<ApplyRepairCompletionResult> first = firstResults.find(request, ApplyRepairCompletionResult.class);
        if (first.isPresent()) {
            return first.get();
        }
        ApplyRepairCompletionResult result = bike.map(found -> apply(command, found, now))
                .orElseGet(() -> new ApplyRepairCompletionResult(
                        command.getRepairNo(), RejectCode.BIKE_NOT_REGISTERED, false, null, null));
        if (!result.isRetryable()) {
            firstResults.save(request, ResultCodes.of(result.rejectCode()), result, now);
        }
        return result;
    }

    private ApplyRepairCompletionResult apply(
            ApplyRepairCompletionCommand command, LockedBike bike, OffsetDateTime now) {
        // 정비 중이 아니면 기다려도 달라지지 않으므로 먼저 본다
        if (bike.usage().status() != UsageStatus.IN_REPAIR) {
            return reject(command, bike, RejectCode.NOT_IN_MAINTENANCE, false);
        }
        if (bike.copy().version() < command.getBikeVersion()) {
            return reject(command, bike, RejectCode.KEY_PENDING, true);
        }
        if (bike.hasPending()) {
            return reject(command, bike, RejectCode.LIMIT_PENDING, true);
        }
        usages.move(bike.usage(), UsageStatus.UNPLACED, null, UsageCause.REPAIR_DONE, command.getRepairNo(), now);
        restrictions.closeByRepair(command.getBikeNo(), now);
        return new ApplyRepairCompletionResult(
                command.getRepairNo(),
                null,
                false,
                UsageStatus.UNPLACED,
                bike.copy().version());
    }

    private static ApplyRepairCompletionResult reject(
            ApplyRepairCompletionCommand command, LockedBike bike, RejectCode rejectCode, boolean isRetryable) {
        return new ApplyRepairCompletionResult(
                command.getRepairNo(),
                rejectCode,
                isRetryable,
                bike.usage().status(),
                bike.copy().version());
    }
}
