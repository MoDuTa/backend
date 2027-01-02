package com.moduta.rental.regional.application.report;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.bike.BikeLocks;
import com.moduta.rental.regional.application.bike.InspectionRequests;
import com.moduta.rental.regional.application.bike.LockedBike;
import com.moduta.rental.regional.application.copy.dto.SyncBlockedCopyCommand;
import com.moduta.rental.regional.application.report.dto.ApplySiteCheckCommand;
import com.moduta.rental.regional.application.report.dto.ApplySiteCheckCommand.SiteResult;
import com.moduta.rental.regional.application.report.dto.ApplySiteCheckResult;
import com.moduta.rental.regional.application.report.dto.ApplySiteCheckResult.BikeState;
import com.moduta.rental.regional.application.request.FirstResults;
import com.moduta.rental.regional.application.request.ResultCodes;
import com.moduta.rental.regional.domain.bike.BikeUsage;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.copy.StationCopyRepository;
import com.moduta.rental.regional.domain.request.ExternalRequest;
import com.moduta.rental.regional.domain.request.ExternalRequestType;
import com.moduta.rental.regional.domain.request.RejectCode;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-RNT-25 고장 신고·미발견·위치 정정 반영(미발견, 위치 정정). 현장에 없는 대기 자전거를 미회수(분실)로 바꾸거나 현재 대여소를 바로잡는다.
 *
 * <p>관리자가 현장을 확인한 뒤에 자전거가 대여되거나 옮겨졌으면 늦은 결정이므로 반영하지 않는다(E1).
 */
@Service
@RequiredArgsConstructor
public class ApplySiteCheck {

    private final BikeLocks bikes;
    private final FirstResults firstResults;
    private final InspectionRequests inspections;
    private final BikeUsageRepository usages;
    private final StationCopyRepository stations;
    private final ApplicationEventPublisher afterCommit;
    private final DatabaseTime databaseTime;

    /** @throws BusinessException 같은 결정 이력 번호로 다른 내용이 왔을 때 */
    @Transactional
    public ApplySiteCheckResult execute(ApplySiteCheckCommand command) {
        Optional<LockedBike> bike = bikes.lock(command.getBikeNo());
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        Optional<ApplySiteCheckResult> first = findFirst(command);
        if (first.isPresent()) {
            return first.get();
        }
        ApplySiteCheckResult result = bike.map(found -> apply(command, found, now))
                .orElseGet(() -> reject(
                        command,
                        bikes.isLocal(command.getBikeNo()) ? RejectCode.BIKE_NOT_REGISTERED : RejectCode.OTHER_TENANT,
                        null));
        ExternalRequestType type = command.getSiteResult() == SiteResult.NOT_FOUND
                ? ExternalRequestType.NOT_FOUND
                : ExternalRequestType.LOCATION_FIX;
        firstResults.save(toRequest(type, command), ResultCodes.of(result.rejectCode()), result, now);
        return result;
    }

    /** 미발견으로 온 번호가 위치 정정으로 다시 올 수 있어 두 종류에서 찾는다(D-RNT-234). 확인 결과도 해시에 들어 있어 종류가 다르면 거절된다. */
    private Optional<ApplySiteCheckResult> findFirst(ApplySiteCheckCommand command) {
        return Stream.of(ExternalRequestType.NOT_FOUND, ExternalRequestType.LOCATION_FIX)
                .flatMap(type -> firstResults.find(toRequest(type, command), ApplySiteCheckResult.class).stream())
                .findFirst();
    }

    private static ExternalRequest toRequest(ExternalRequestType type, ApplySiteCheckCommand command) {
        return ExternalRequest.of(
                type,
                command.getDecisionId(),
                command.getBikeNo(),
                command.getCheckedAt(),
                command.getReportId(),
                command.getSiteResult(),
                command.getStationId(),
                command.getCheckedAt());
    }

    private ApplySiteCheckResult apply(ApplySiteCheckCommand command, LockedBike bike, OffsetDateTime now) {
        RejectCode rejectCode = check(command, bike.usage());
        if (rejectCode != null) {
            if (rejectCode == RejectCode.STATION_NOT_FOUND) {
                afterCommit.publishEvent(SyncBlockedCopyCommand.station(stationIdOf(command)));
            }
            return reject(command, rejectCode, BikeState.of(bike.usage()));
        }
        switch (command.getSiteResult()) {
            case NOT_FOUND -> lose(command, bike, now);
            case RELOCATED -> relocate(command, bike, now);
        }
        BikeState changed = BikeState.of(usages.get(command.getBikeNo()));
        return new ApplySiteCheckResult(command.getDecisionId(), command.getSiteResult(), null, changed);
    }

    /** 반영할 수 없는 이유를 하나만 고른다. 자전거가 그대로일 때만 사본에 없는 대여소인지 본다. */
    private @Nullable RejectCode check(ApplySiteCheckCommand command, BikeUsage usage) {
        boolean isRelocation = command.getSiteResult() == SiteResult.RELOCATED;
        if (isRelocation && !bikes.isLocal(stationIdOf(command))) {
            return RejectCode.OTHER_TENANT;
        }
        if (usage.status() != UsageStatus.IDLE || usage.stateChangedAt().isAfter(command.getCheckedAt())) {
            return RejectCode.STATE_MISMATCH;
        }
        return isRelocation && stations.findStatus(stationIdOf(command)).isEmpty()
                ? RejectCode.STATION_NOT_FOUND
                : null;
    }

    private void lose(ApplySiteCheckCommand command, LockedBike bike, OffsetDateTime now) {
        usages.loseByNotFound(bike.usage(), command.getDecisionId(), now);
        inspections.request(command.getBikeNo(), "UNRECOVERED", command.getDecisionId(), command.getCheckedAt(), now);
        bikes.removeFromStock(bike, now);
    }

    /** 이미 그 대여소에 있으면 바꾼 시각도 그대로 둔다. 바꾸면 먼저 확인한 다른 신고의 결정이 거절된다(D-RNT-240). */
    private void relocate(ApplySiteCheckCommand command, LockedBike bike, OffsetDateTime now) {
        String stationId = stationIdOf(command);
        if (stationId.equals(bike.usage().currentStationId())) {
            return;
        }
        usages.relocate(bike.usage(), stationId, command.getDecisionId(), now);
        bikes.moveStock(bike, stationId, now);
    }

    private static ApplySiteCheckResult reject(
            ApplySiteCheckCommand command, RejectCode rejectCode, @Nullable BikeState bike) {
        return new ApplySiteCheckResult(command.getDecisionId(), command.getSiteResult(), rejectCode, bike);
    }

    /** 위치 정정에는 대여소가 반드시 있다. API가 먼저 확인한다. */
    private static String stationIdOf(ApplySiteCheckCommand command) {
        return Objects.requireNonNull(command.getStationId());
    }
}
