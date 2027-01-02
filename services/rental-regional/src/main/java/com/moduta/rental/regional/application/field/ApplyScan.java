package com.moduta.rental.regional.application.field;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.bike.BikeLocks;
import com.moduta.rental.regional.application.bike.LockedBike;
import com.moduta.rental.regional.application.copy.dto.SyncBlockedCopyCommand;
import com.moduta.rental.regional.application.field.dto.ApplyScanCommand;
import com.moduta.rental.regional.application.field.dto.ApplyScanResult;
import com.moduta.rental.regional.application.field.dto.ScanType;
import com.moduta.rental.regional.application.port.LongUnrecoveredEventPort;
import com.moduta.rental.regional.application.request.FirstResults;
import com.moduta.rental.regional.application.request.ResultCodes;
import com.moduta.rental.regional.domain.bike.BikeUsage;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.bike.LongUnrecovered;
import com.moduta.rental.regional.domain.bike.UsageCause;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.copy.StationCopyRepository;
import com.moduta.rental.regional.domain.request.ExternalRequest;
import com.moduta.rental.regional.domain.request.ExternalRequestType;
import com.moduta.rental.regional.domain.request.RejectCode;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-RNT-24 현장 작업 반영(수거, 회수, 거치, 센터 상차, 센터 하차). 이용 상태가 맞을 때만 자전거를 옮기고, 아니면 지금 상태를 돌려준다.
 *
 * <p>거절도 확정된 결과라 저장한다. 배송기사가 다시 스캔하면 새 스캔 고유값으로 온다.
 */
@Service
@RequiredArgsConstructor
public class ApplyScan {

    /** 사본에 아직 없는 대여소는 설치 대기로 답한다(E3) */
    private static final String UNKNOWN_STATION_STATUS = "WAIT_INSTALL";

    private final BikeLocks bikes;
    private final FirstResults firstResults;
    private final BikeUsageRepository usages;
    private final StationCopyRepository stations;
    private final LongUnrecoveredEventPort longUnrecoveredEvents;
    private final ApplicationEventPublisher afterCommit;
    private final DatabaseTime databaseTime;

    @Transactional
    public ApplyScanResult execute(ApplyScanCommand command) {
        ExternalRequest request = ExternalRequest.of(
                ExternalRequestType.SCAN,
                command.getScanId(),
                command.getBikeNo(),
                command.getScannedAt(),
                command.getScanType(),
                command.getTaskId(),
                command.getStationId(),
                command.getCenterId(),
                command.getScannedAt());
        Optional<LockedBike> bike = bikes.lock(command.getBikeNo());
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        Optional<ApplyScanResult> first = firstResults.find(request, ApplyScanResult.class);
        if (first.isPresent()) {
            return first.get();
        }
        ApplyScanResult result = bike.map(found -> apply(command, found, now))
                .orElseGet(() -> ApplyScanResult.builder()
                        .scanId(command.getScanId())
                        .rejectCode(
                                bikes.isLocal(command.getBikeNo())
                                        ? RejectCode.BIKE_NOT_REGISTERED
                                        : RejectCode.NOT_TASK_BIKE)
                        .build());
        firstResults.save(request, ResultCodes.of(result.rejectCode()), result, now);
        return result;
    }

    private ApplyScanResult apply(ApplyScanCommand command, LockedBike bike, OffsetDateTime now) {
        // 판정과 응답이 같은 값을 쓰도록 한 번만 읽는다. 대여소 사본은 잠그지 않아 그사이 바뀔 수 있다
        String stationStatus = command.getScanType() == ScanType.DOCK ? stationStatus(stationIdOf(command)) : null;
        RejectCode rejectCode = check(command, bike, stationStatus);
        if (rejectCode != null) {
            return reject(command, bike, rejectCode, stationStatus);
        }
        return switch (command.getScanType()) {
            case COLLECT -> move(command, bike, UsageStatus.IN_TRANSIT, UsageCause.COLLECT, now);
            case RECOVER -> move(command, bike, UsageStatus.IN_TRANSIT, UsageCause.RECOVER, now);
            case DOCK -> move(command, bike, UsageStatus.IDLE, UsageCause.DOCK, now);
            case CENTER_LOAD -> move(command, bike, UsageStatus.IN_TRANSIT, UsageCause.CENTER_LOAD, now);
            case CENTER_UNLOAD -> move(command, bike, UsageStatus.UNPLACED, UsageCause.CENTER_UNLOAD, now);
        };
    }

    /** 반영할 수 없는 이유를 하나만 고른다. 거치는 점검 → 대여소 → 단말 순이다(E3·E8·E9). */
    private @Nullable RejectCode check(ApplyScanCommand command, LockedBike bike, @Nullable String stationStatus) {
        UsageStatus status = bike.usage().status();
        return switch (command.getScanType()) {
            case COLLECT -> {
                if (status != UsageStatus.IDLE) {
                    yield RejectCode.STATE_MISMATCH;
                }
                yield Objects.equals(bike.usage().currentStationId(), command.getStationId())
                        ? null
                        : RejectCode.NOT_TASK_BIKE;
            }
            case RECOVER ->
                status == UsageStatus.IDLE || status == UsageStatus.UNRECOVERED ? null : RejectCode.STATE_MISMATCH;
            case DOCK -> {
                if (status != UsageStatus.IN_TRANSIT && status != UsageStatus.UNPLACED) {
                    yield RejectCode.STATE_MISMATCH;
                }
                yield bike.isInspection()
                        ? RejectCode.INSPECTION
                        : checkDock(stationIdOf(command), stationStatus, bike);
            }
            case CENTER_LOAD -> checkCenter(bike, UsageStatus.UNPLACED);
            case CENTER_UNLOAD -> checkCenter(bike, UsageStatus.IN_TRANSIT);
        };
    }

    private @Nullable RejectCode checkDock(String stationId, @Nullable String stationStatus, LockedBike bike) {
        if (!bikes.isLocal(stationId)) {
            return RejectCode.STATION_OTHER_TENANT;
        }
        if (!"OPERATING".equals(stationStatus)) {
            return RejectCode.STATION_NOT_OPERATING;
        }
        return bike.copy().hasPublicKey() ? null : RejectCode.DEVICE_UNLINKED;
    }

    private static @Nullable RejectCode checkCenter(LockedBike bike, UsageStatus expected) {
        if (bike.usage().status() != expected) {
            return RejectCode.STATE_MISMATCH;
        }
        return bike.isInspection() ? RejectCode.INSPECTION : null;
    }

    private ApplyScanResult move(
            ApplyScanCommand command, LockedBike bike, UsageStatus to, UsageCause cause, OffsetDateTime now) {
        BikeUsage before = bike.usage();
        String toStationId = to == UsageStatus.IDLE ? stationIdOf(command) : null;
        long longChangeSeq = usages.move(before, to, toStationId, cause, command.getScanId(), now);
        if (before.isLongUnrecovered()) {
            longUnrecoveredEvents.publishChanged(new LongUnrecovered(before.bikeNo(), false, longChangeSeq, now), now);
        }
        bikes.removeFromStock(bike, now);
        if (toStationId != null && bike.canBeRentedWhenIdle()) {
            bikes.addToStock(toStationId, now);
        }
        return ApplyScanResult.builder()
                .scanId(command.getScanId())
                .usageStatus(to)
                .currentStationId(toStationId)
                .isInspection(bike.isInspection())
                .isFirstDock(to == UsageStatus.IDLE ? before.status() == UsageStatus.UNPLACED : null)
                .build();
    }

    private ApplyScanResult reject(
            ApplyScanCommand command, LockedBike bike, RejectCode rejectCode, @Nullable String stationStatus) {
        if (rejectCode == RejectCode.STATION_NOT_OPERATING) {
            afterCommit.publishEvent(SyncBlockedCopyCommand.station(stationIdOf(command)));
        } else if (rejectCode == RejectCode.DEVICE_UNLINKED) {
            afterCommit.publishEvent(SyncBlockedCopyCommand.bike(command.getBikeNo()));
        }
        return ApplyScanResult.builder()
                .scanId(command.getScanId())
                .rejectCode(rejectCode)
                .usageStatus(bike.usage().status())
                .currentStationId(bike.usage().currentStationId())
                .isInspection(bike.isInspection())
                .stationStatus(rejectCode == RejectCode.STATION_NOT_OPERATING ? stationStatus : null)
                .build();
    }

    private String stationStatus(String stationId) {
        return stations.findStatus(stationId).orElse(UNKNOWN_STATION_STATUS);
    }

    /** 수거와 거치에는 대여소가 반드시 있다. API가 먼저 확인한다. */
    private static String stationIdOf(ApplyScanCommand command) {
        return Objects.requireNonNull(command.getStationId());
    }
}
