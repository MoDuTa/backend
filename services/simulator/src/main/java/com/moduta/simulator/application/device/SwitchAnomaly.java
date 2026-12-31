package com.moduta.simulator.application.device;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.simulator.application.device.DeviceLocker.SettledDevice;
import com.moduta.simulator.application.device.dto.AnomalyTargetResult;
import com.moduta.simulator.application.device.dto.SwitchAnomalyCommand;
import com.moduta.simulator.application.device.dto.SwitchAnomalyResult;
import com.moduta.simulator.application.device.mapper.DeviceResultMapper;
import com.moduta.simulator.domain.SimulatorErrorCode;
import com.moduta.simulator.domain.action.ConsoleAction;
import com.moduta.simulator.domain.action.ConsoleActionRepository;
import com.moduta.simulator.domain.action.ConsoleActionType;
import com.moduta.simulator.domain.action.ConsoleTargetType;
import com.moduta.simulator.domain.anomaly.AnomalyOutcome;
import com.moduta.simulator.domain.anomaly.AnomalySetting;
import com.moduta.simulator.domain.anomaly.AnomalySettingId;
import com.moduta.simulator.domain.anomaly.AnomalySettingRepository;
import com.moduta.simulator.domain.anomaly.AnomalyTargetType;
import com.moduta.simulator.domain.anomaly.AnomalyType;
import com.moduta.simulator.domain.anomaly.RequestedAnomaly;
import com.moduta.simulator.domain.copy.VirtualBeaconRepository;
import com.moduta.simulator.domain.device.DeviceSessionRepository;
import com.moduta.simulator.domain.device.UnlockAttemptRepository;
import com.moduta.simulator.domain.device.VirtualDeviceRepository;
import com.moduta.simulator.domain.device.VirtualLocationRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-SIM-04 이상 재현. 가상 단말·가상 비콘·결제 시뮬레이터의 이상 상황을 켜고 끄고, 무단 열림과 재부팅은 바로 한 번 한다.
 *
 * <p>대상마다 트랜잭션을 나눈다. 여러 단말을 함께 잠그면 앱 요청이 오래 기다리고, 도착한 대여소를 단말보다 먼저 잡는 순서도 지킬 수 없다(ERD 3.14).
 */
@Service
@RequiredArgsConstructor
public class SwitchAnomaly {

    private final AnomalySettingRepository anomalySettings;
    private final VirtualDeviceRepository devices;
    private final VirtualBeaconRepository beacons;
    private final VirtualLocationRepository locations;
    private final DeviceSessionRepository sessions;
    private final UnlockAttemptRepository attempts;
    private final ConsoleActionRepository actions;
    private final DeviceLocker deviceLocker;
    private final DatabaseTime databaseTime;
    private final DeviceResultMapper mapper;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transaction;

    public SwitchAnomalyResult execute(SwitchAnomalyCommand command) {
        checkInput(command);
        List<String> targetIds = findTargets(command);
        List<AnomalyTargetResult> results = targetIds.stream()
                .map(targetId -> switchTarget(command, targetId))
                .toList();
        return SwitchAnomalyResult.builder()
                .results(results)
                .activeAnomalies(mapper.toActiveAnomalies(
                        anomalySettings.findByTargetTypeAndTargetIdInOrderByTurnedOnAtAscAnomalyTypeAsc(
                                command.getTargetType(), targetIds)))
                .build();
    }

    private static void checkInput(SwitchAnomalyCommand command) {
        boolean isPg = command.getTargetType() == AnomalyTargetType.PG;
        if (isPg == (command.getTargetIds() != null)) {
            throw new BusinessException(SimulatorErrorCode.SIM_INVALID_REQUEST);
        }
        if (!command.getAnomalyType().isApplicableTo(command.getTargetType(), command.isEnabled())) {
            throw new BusinessException(SimulatorErrorCode.SIM_ANOMALY_TARGET_MISMATCH);
        }
    }

    /** 하나라도 없으면 전체를 거절한다. 가상 단말과 비콘은 지우지 않으므로 바꾸는 동안 없어지지 않는다. */
    private List<String> findTargets(SwitchAnomalyCommand command) {
        if (command.getTargetIds() == null) {
            return List.of(AnomalySetting.PG_TARGET_ID);
        }
        List<String> targetIds = command.getTargetIds().stream().distinct().toList();
        int found = command.getTargetType() == AnomalyTargetType.DEVICE
                ? devices.countByIds(targetIds)
                : beacons.countByIds(targetIds);
        if (found != targetIds.size()) {
            throw new BusinessException(SimulatorErrorCode.SIM_TARGET_NOT_FOUND);
        }
        return targetIds;
    }

    private AnomalyTargetResult switchTarget(SwitchAnomalyCommand command, String targetId) {
        if (command.getTargetType() == AnomalyTargetType.BEACON) {
            lockArrivedNear(targetId);
        }
        return Objects.requireNonNull(transaction.execute(status -> apply(command, targetId)));
    }

    /**
     * 비콘을 바꾸기 전에, 그 대여소에 이미 도착한 자전거의 예약한 잠금을 먼저 한다(D-SIM-41). 다른 처리가 잠그는 중이면 끝날 때까지 기다린다.
     *
     * <p>한 대라도 잠그지 못하면 비콘을 바꾸지 않는다. 바꾸면 그 자전거는 도착한 때와 다른 비콘 상태로 잠긴다.
     */
    private void lockArrivedNear(String beaconId) {
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        for (String deviceId : locations.findArrivedToLockNear(beaconId, now)) {
            transaction.executeWithoutResult(status -> deviceLocker.lock(deviceId));
        }
    }

    private AnomalyTargetResult apply(SwitchAnomalyCommand command, String targetId) {
        String bikeNo = command.getTargetType() == AnomalyTargetType.DEVICE ? lockDevice(targetId) : null;
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        AnomalyTargetResult result = change(command, targetId, now);
        if (result.getOutcome().isChanged()) {
            record(command, targetId, bikeNo, now);
        }
        return result;
    }

    /**
     * 단말을 잠그고, 도착했으면 예약한 잠금을 바꾸기 전의 재현으로 먼저 한다(D-SIM-41).
     *
     * @return 연결된 자전거. 연결되지 않은 단말이면 null
     */
    private @Nullable String lockDevice(String deviceId) {
        SettledDevice settled = deviceLocker.lock(deviceId);
        // 연결 대기로 읽었어도 잠그기를 기다리는 사이 연결됐을 수 있다. 방금 연결된 단말은 창고에 있어 도착할 것이 없다
        return settled == null
                ? devices.lockAndFindBikeNo(deviceId)
                : settled.locked().device().getBikeNo();
    }

    private AnomalyTargetResult change(SwitchAnomalyCommand command, String targetId, OffsetDateTime now) {
        RequestedAnomaly anomaly = command.getAnomalyType();
        if (anomaly == RequestedAnomaly.FORCE_OPEN) {
            // 대여도 사건도 만들지 않는다. rental은 다음 상태 보고에서 안다
            return result(
                    targetId, devices.openIfLocked(targetId) == 1 ? AnomalyOutcome.DONE : AnomalyOutcome.ALREADY_OPEN);
        }
        if (anomaly == RequestedAnomaly.REBOOT) {
            reboot(targetId, now);
            return result(targetId, AnomalyOutcome.DONE);
        }
        AnomalySettingId id =
                new AnomalySettingId(command.getTargetType(), targetId, Objects.requireNonNull(anomaly.getSetting()));
        return command.isEnabled() ? turnOn(id, command.getOperatorId(), now) : turnOff(id, now);
    }

    /** 메모리에만 있던 것을 버린다. 대여 번호, 해제 실행 기록, 미전송 사건, 마지막 잠금 결과는 남는다(D-SIM-31, D-SIM-44). */
    private void reboot(String deviceId, OffsetDateTime now) {
        devices.reboot(deviceId, now);
        sessions.discardKey(deviceId);
        attempts.discardIssued(deviceId);
    }

    private AnomalyTargetResult turnOn(AnomalySettingId id, String operatorId, OffsetDateTime now) {
        while (anomalySettings.turnOnIfAbsent(id, operatorId, now) == 0) {
            Optional<AnomalySetting> existing = anomalySettings.findById(id);
            if (existing.isPresent()) {
                return AnomalyTargetResult.builder()
                        .targetId(id.targetId())
                        .outcome(AnomalyOutcome.ALREADY_ON)
                        .turnedOnAt(existing.get().getTurnedOnAt())
                        .build();
            }
            // 비콘과 결제 시뮬레이터는 잠글 행이 없어, 읽기 전에 다른 요청이 껐을 수 있다. 다시 켠다
        }
        return AnomalyTargetResult.builder()
                .targetId(id.targetId())
                .outcome(AnomalyOutcome.TURNED_ON)
                .turnedOnAt(now)
                .build();
    }

    private AnomalyTargetResult turnOff(AnomalySettingId id, OffsetDateTime now) {
        if (anomalySettings.turnOff(id) == 0) {
            return result(id.targetId(), AnomalyOutcome.NOT_ON);
        }
        // 커밋한 뒤 바로 보낸다. 보내지 못하면 당겨 둔 시각에 따라 1분 주기가 다시 보낸다(S1)
        if (id.anomalyType() == AnomalyType.LTE_DOWN && devices.sendPendingAt(id.targetId(), now) == 1) {
            events.publishEvent(new SendEvents.Requested(id.targetId()));
        }
        return result(id.targetId(), AnomalyOutcome.TURNED_OFF);
    }

    private void record(SwitchAnomalyCommand command, String targetId, @Nullable String bikeNo, OffsetDateTime now) {
        RequestedAnomaly anomaly = command.getAnomalyType();
        ConsoleActionType actionType = switch (anomaly) {
            case FORCE_OPEN -> ConsoleActionType.FORCE_OPEN;
            case REBOOT -> ConsoleActionType.REBOOT;
            default -> command.isEnabled() ? ConsoleActionType.ANOMALY_ON : ConsoleActionType.ANOMALY_OFF;
        };
        boolean isPg = command.getTargetType() == AnomalyTargetType.PG;
        actions.insertAll(List.of(new ConsoleAction(
                command.getOperatorId(),
                actionType,
                ConsoleTargetType.valueOf(command.getTargetType().name()),
                isPg ? null : targetId,
                bikeNo,
                Map.of("anomalyType", anomaly.name()),
                now)));
    }

    private static AnomalyTargetResult result(String targetId, AnomalyOutcome outcome) {
        return AnomalyTargetResult.builder().targetId(targetId).outcome(outcome).build();
    }
}
