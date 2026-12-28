package com.moduta.simulator.application.device;

import com.moduta.common.core.error.BusinessException;
import com.moduta.simulator.application.device.DeviceLocker.SettledDevice;
import com.moduta.simulator.application.device.LeverLocker.LeverLock;
import com.moduta.simulator.application.device.dto.OperateBikeCommand;
import com.moduta.simulator.application.device.dto.OperateBikeResult;
import com.moduta.simulator.domain.SimulatorErrorCode;
import com.moduta.simulator.domain.action.ConsoleAction;
import com.moduta.simulator.domain.action.ConsoleActionRepository;
import com.moduta.simulator.domain.action.ConsoleTargetType;
import com.moduta.simulator.domain.copy.StationCopyRepository;
import com.moduta.simulator.domain.device.BeaconSighting;
import com.moduta.simulator.domain.device.BikeOperation;
import com.moduta.simulator.domain.device.Destination;
import com.moduta.simulator.domain.device.DestinationType;
import com.moduta.simulator.domain.device.LockOutcome;
import com.moduta.simulator.domain.device.SeenBeacon;
import com.moduta.simulator.domain.device.VirtualDevice;
import com.moduta.simulator.domain.device.VirtualDeviceRepository;
import com.moduta.simulator.domain.device.VirtualLocation;
import com.moduta.simulator.domain.device.VirtualLocationRepository;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-SIM-03 가상 자전거 옮기기·잠그기. 시민의 주행·반납과 배송기사의 운반을 대신한다. 잠금을 풀지는 않는다.
 *
 * <p>같은 단말의 조작은 단말 행을 잠가 차례로 한다. 이동 중이면 멈추기만 받는다(E4, D-SIM-23).
 */
@Service
@RequiredArgsConstructor
public class OperateBike {

    private final StationCopyRepository stations;
    private final VirtualDeviceRepository devices;
    private final VirtualLocationRepository locations;
    private final DeviceLocker deviceLocker;
    private final LeverLocker levers;
    private final ConsoleActionRepository actions;

    @Transactional
    public OperateBikeResult execute(OperateBikeCommand command) {
        checkInput(command);
        String deviceId = devices.findIdByBikeNo(command.getBikeNo());
        if (deviceId == null) {
            throw new BusinessException(SimulatorErrorCode.SIM_DEVICE_NOT_LINKED);
        }
        Destination destination = command.getDestination();
        lockStations(deviceId, destination == null ? null : destination.stationId());
        SettledDevice settled = deviceLocker.lock(deviceId);
        if (settled == null || !settled.locked().device().getBikeNo().equals(command.getBikeNo())) {
            // 잠금을 기다리는 사이 식별번호를 떼거나 다른 자전거에 이었다
            throw new BusinessException(SimulatorErrorCode.SIM_DEVICE_NOT_LINKED);
        }
        BikeOperation operation = command.getOperation();
        if (operation == BikeOperation.STOP) {
            return stop(command, settled);
        }
        if (settled.location().isMoving()) {
            throw new BusinessException(SimulatorErrorCode.SIM_DEVICE_MOVING);
        }
        @Nullable LeverLock lock = null;
        if (destination != null) {
            lock = move(command, destination, settled);
        } else {
            // 방금 도착해 예약한 잠금을 했으면 그것이 이 잠그기의 결과다. 한 번 더 잠그지 않는다(D-SIM-41)
            lock = settled.reservedLock() != null
                    ? settled.reservedLock()
                    : levers.lock(settled.locked(), settled.location(), settled.now());
        }
        record(command, deviceId, lock, settled.now());
        return result(deviceId, lock);
    }

    /**
     * 대여소를 단말보다 먼저 잡는다. 놓기와 순서가 같아야 서로 기다리지 않는다. 앞선 이동의 도착을 확정할 때 그 대여소의 외래 키도 잡으므로 함께 번호순으로 잡는다(ERD
     * 3.2).
     */
    private void lockStations(String deviceId, @Nullable String destinationId) {
        if (destinationId == null) {
            // 앞선 이동의 도착 대여소 하나뿐이라 단말을 잠글 때 먼저 잡는다
            return;
        }
        String arrivingId = locations.findMovingTo(deviceId);
        List<String> locked = stations.lockForPlacement(
                arrivingId == null ? List.of(destinationId) : List.of(arrivingId, destinationId));
        if (!locked.contains(destinationId)) {
            throw new BusinessException(SimulatorErrorCode.SIM_STATION_NOT_FOUND);
        }
    }

    /** 옮긴다. 바로 도착하고 잠그기까지 있으면 이어서 잠근다. */
    private @Nullable LeverLock move(OperateBikeCommand command, Destination destination, SettledDevice settled) {
        String deviceId = settled.locked().device().getDeviceId();
        OffsetDateTime now = settled.now();
        boolean isLocking = command.getOperation().isLocking();
        int travelSeconds = Objects.requireNonNullElse(command.getTravelSeconds(), 0);
        if (travelSeconds == 0) {
            locations.place(
                    List.of(deviceId),
                    destination.type().getLocationType(),
                    destination.stationId(),
                    destination.latitude(),
                    destination.longitude(),
                    now);
            return isLocking ? levers.lock(settled.locked(), locations.get(deviceId), now) : null;
        }
        if (destination.type() != DestinationType.STATION
                && !destination.hasPoint()
                && !settled.location().hasPoint()) {
            // 출발 좌표도 도착 좌표도 알 수 없어 이동 중의 좌표를 계산하지 못한다
            throw new BusinessException(SimulatorErrorCode.SIM_INVALID_REQUEST);
        }
        locations.startMoving(deviceId, destination, now, now.plusSeconds(travelSeconds), isLocking);
        return isLocking ? new LeverLock(LockOutcome.PENDING_ARRIVAL, BeaconSighting.NONE) : null;
    }

    /** A3. 이동 중이 아니면 바꾼 것이 없으므로 조작 기록도 남기지 않는다. */
    private OperateBikeResult stop(OperateBikeCommand command, SettledDevice settled) {
        String deviceId = settled.locked().device().getDeviceId();
        VirtualLocation location = settled.location();
        if (location.isMoving()
                && locations.stop(deviceId, Objects.requireNonNull(location.getMoveArriveAt()), settled.now()) == 1) {
            record(command, deviceId, null, settled.now());
        }
        return result(deviceId, null);
    }

    /** 조작에 맞지 않는 값이 함께 오면 잘못 고른 것일 수 있어 하지 않는다. */
    private static void checkInput(OperateBikeCommand command) {
        Destination destination = command.getDestination();
        boolean isMoving = command.getOperation().isMoving();
        if (isMoving != (destination != null)
                || (!isMoving && command.getTravelSeconds() != null)
                || (destination != null && !destination.isValid())) {
            throw new BusinessException(SimulatorErrorCode.SIM_INVALID_REQUEST);
        }
    }

    private void record(OperateBikeCommand command, String deviceId, @Nullable LeverLock lock, OffsetDateTime now) {
        Map<String, Object> detail = new LinkedHashMap<>();
        Destination destination = command.getDestination();
        if (destination != null) {
            detail.put("destinationType", destination.type().name());
            if (destination.stationId() != null) {
                detail.put("stationId", destination.stationId());
            }
            if (destination.latitude() != null && destination.longitude() != null) {
                detail.put("latitude", destination.latitude());
                detail.put("longitude", destination.longitude());
            }
            detail.put("travelSeconds", Objects.requireNonNullElse(command.getTravelSeconds(), 0));
        }
        if (lock != null) {
            detail.put("lockOutcome", lock.outcome().name());
        }
        actions.insertAll(List.of(new ConsoleAction(
                command.getOperatorId(),
                command.getOperation().getActionType(),
                ConsoleTargetType.DEVICE,
                deviceId,
                command.getBikeNo(),
                detail,
                now)));
    }

    private OperateBikeResult result(String deviceId, @Nullable LeverLock lock) {
        VirtualDevice device = Objects.requireNonNull(devices.findLinked(deviceId));
        VirtualLocation location = locations.get(deviceId);
        BeaconSighting beacons = lock == null ? BeaconSighting.NONE : lock.beacons();
        SeenBeacon own = beacons.own();
        SeenBeacon other = beacons.other();
        return OperateBikeResult.builder()
                .bikeNo(device.getBikeNo())
                .locationType(location.getLocationType())
                .stationId(location.getStationId())
                .arriveAt(location.getMoveArriveAt())
                .lockState(device.getLockState())
                .lockOutcome(lock == null ? null : lock.outcome())
                .ownBeaconId(own == null ? null : own.beaconId())
                .otherBeaconTenantId(other == null ? null : other.tenantId())
                .otherBeaconId(other == null ? null : other.beaconId())
                .build();
    }
}
