package com.moduta.rental.regional.application.field;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.bike.BikeLocks;
import com.moduta.rental.regional.application.bike.InspectionRequests;
import com.moduta.rental.regional.application.bike.LockedBike;
import com.moduta.rental.regional.application.field.dto.ApplyRecoveryFailureCommand;
import com.moduta.rental.regional.application.field.dto.ApplyRecoveryFailureResult;
import com.moduta.rental.regional.application.port.LongUnrecoveredEventPort;
import com.moduta.rental.regional.application.request.FirstResults;
import com.moduta.rental.regional.application.request.ResultCodes;
import com.moduta.rental.regional.domain.anomaly.Anomaly;
import com.moduta.rental.regional.domain.anomaly.AnomalyRepository;
import com.moduta.rental.regional.domain.anomaly.AnomalyType;
import com.moduta.rental.regional.domain.bike.BikeUsage;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.bike.LongResend;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.request.ExternalRequest;
import com.moduta.rental.regional.domain.request.ExternalRequestType;
import com.moduta.rental.regional.domain.request.RejectCode;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-RNT-24 현장 작업 반영(회수 실패 신고). 바로 장기 미회수로 표시해 다른 기사에게 다시 배정되지 않게 한다(D-RNT-99).
 *
 * <p>신고한 뒤에 자전거가 회수되거나 대여됐으면 늦은 신고이므로 반영하지 않는다(E6).
 */
@Service
@RequiredArgsConstructor
public class ApplyRecoveryFailure {

    private final BikeLocks bikes;
    private final FirstResults firstResults;
    private final InspectionRequests inspections;
    private final BikeUsageRepository usages;
    private final AnomalyRepository anomalies;
    private final LongUnrecoveredEventPort longUnrecoveredEvents;
    private final DatabaseTime databaseTime;

    @Transactional
    public ApplyRecoveryFailureResult execute(ApplyRecoveryFailureCommand command) {
        ExternalRequest request = ExternalRequest.of(
                ExternalRequestType.RECOVERY_FAIL,
                command.getFailureReportId(),
                command.getBikeNo(),
                command.getReportedAt(),
                command.getTaskId(),
                command.getReportedAt());
        Optional<LockedBike> bike = bikes.lock(command.getBikeNo());
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        Optional<ApplyRecoveryFailureResult> first = firstResults.find(request, ApplyRecoveryFailureResult.class);
        if (first.isPresent()) {
            return first.get();
        }
        ApplyRecoveryFailureResult result = bike.map(found -> apply(command, found, now))
                .orElseGet(() -> new ApplyRecoveryFailureResult(
                        command.getFailureReportId(),
                        bikes.isLocal(command.getBikeNo()) ? RejectCode.BIKE_NOT_REGISTERED : RejectCode.NOT_TASK_BIKE,
                        null,
                        null,
                        null,
                        null));
        firstResults.save(request, ResultCodes.of(result.rejectCode()), result, now);
        return result;
    }

    private ApplyRecoveryFailureResult apply(ApplyRecoveryFailureCommand command, LockedBike bike, OffsetDateTime now) {
        BikeUsage usage = bike.usage();
        String reportId = command.getFailureReportId();
        boolean isIdle = usage.status() == UsageStatus.IDLE;
        boolean isExpectedStatus = isIdle || usage.status() == UsageStatus.UNRECOVERED;
        if (!isExpectedStatus || usage.stateChangedAt().isAfter(command.getReportedAt())) {
            return new ApplyRecoveryFailureResult(
                    reportId,
                    RejectCode.STATE_MISMATCH,
                    usage.status(),
                    usage.unrecoveredReason(),
                    usage.currentStationId(),
                    usage.isLongUnrecovered());
        }
        if (isIdle) {
            usages.loseByRecoveryFailure(usage, reportId, now);
            inspections.request(usage.bikeNo(), "UNRECOVERED", reportId, command.getReportedAt(), now);
            bikes.removeFromStock(bike, now);
        }
        longUnrecoveredEvents.publishChanged(
                usages.markLongUnrecovered(usage.bikeNo(), command.getReportedAt(), now.plus(LongResend.FIRST)), now);
        anomalies.insertIfAbsent(new Anomaly(
                AnomalyType.RECOVERY_FAIL,
                usage.bikeNo(),
                usage.currentStationId(),
                reportId,
                AnomalyType.RECOVERY_FAIL + ":" + reportId,
                Map.of(
                        "taskId",
                        command.getTaskId(),
                        "reportedAt",
                        command.getReportedAt().toString()),
                command.getReportedAt()));
        return new ApplyRecoveryFailureResult(
                reportId,
                null,
                UsageStatus.UNRECOVERED,
                isIdle ? "LOST" : usage.unrecoveredReason(),
                isIdle ? null : usage.currentStationId(),
                true);
    }
}
