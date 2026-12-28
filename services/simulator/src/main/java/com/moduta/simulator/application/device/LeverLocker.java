package com.moduta.simulator.application.device;

import com.moduta.simulator.application.device.DeviceEventLog.Draft;
import com.moduta.simulator.config.BleProperties;
import com.moduta.simulator.domain.anomaly.AnomalyType;
import com.moduta.simulator.domain.device.BeaconSighting;
import com.moduta.simulator.domain.device.DeviceEvent;
import com.moduta.simulator.domain.device.DeviceEventType;
import com.moduta.simulator.domain.device.DeviceSession;
import com.moduta.simulator.domain.device.DeviceSessionRepository;
import com.moduta.simulator.domain.device.GpsPoint;
import com.moduta.simulator.domain.device.LockOutcome;
import com.moduta.simulator.domain.device.LockResultRepository;
import com.moduta.simulator.domain.device.LockState;
import com.moduta.simulator.domain.device.NewLockResult;
import com.moduta.simulator.domain.device.VirtualDevice;
import com.moduta.simulator.domain.device.VirtualDeviceRepository;
import com.moduta.simulator.domain.device.VirtualLocation;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * F-SIM-03 가상 자전거 옮기기·잠그기의 3~6단계. 콘솔의 잠그기와 도착 뒤 잠금이 함께 쓰며, 단말 행을 잠근 트랜잭션 안에서 부른다.
 *
 * <p>반납이 되는지는 판정하지 않는다. 잠금 결과를 받은 rental이 정한다.
 */
@Component
@RequiredArgsConstructor
class LeverLocker {

    /**
     * 잠그기의 결과.
     *
     * @param beacons 잠근 곳에서 인식한 비콘. 이미 잠겨 있어 잠그지 않았으면 없다
     */
    record LeverLock(LockOutcome outcome, BeaconSighting beacons) {}

    private final VirtualDeviceRepository devices;
    private final DeviceSessionRepository sessions;
    private final LockResultRepository lockResults;
    private final BeaconScanner beacons;
    private final GpsSensor gps;
    private final DeviceEventLog eventLog;
    private final BleProperties ble;

    /** 열려 있을 때만 잠그고 잠금 결과를 한 번 만든다. 이미 잠겨 있으면 아무것도 바꾸지 않는다(E1). */
    LeverLock lock(LockedCandidate locked, VirtualLocation location, OffsetDateTime now) {
        VirtualDevice device = locked.device();
        String deviceId = device.getDeviceId();
        boolean isFullyLocked = !locked.has(AnomalyType.LEVER_HALF_LOCKED);
        if (device.getLockState() == LockState.LOCKED || (isFullyLocked && devices.lockIfOpen(deviceId) == 0)) {
            return new LeverLock(LockOutcome.ALREADY_LOCKED, BeaconSighting.NONE);
        }
        BeaconSighting seen = beacons.scan(device, location, now);
        List<GpsPoint> points = gps.measureForLock(locked, location, now);
        DeviceSession session = sessions.find(deviceId);
        // 덜 잠겼거나 비콘을 인식하지 못하면 대여가 이어질 수 있어 세션을 남긴다
        boolean isSessionDiscarded = isFullyLocked && session != null && seen.own() != null;
        List<DeviceEvent> events = eventLog.sign(
                locked,
                now,
                new Draft(
                        DeviceEventType.LOCK_RESULT,
                        session == null ? null : session.getRentalId(),
                        null,
                        DeviceMessages.lockResultContent(isFullyLocked, isSessionDiscarded, seen, ble.rssi(), points)));
        eventLog.append(events, now);
        lockResults.replace(new NewLockResult(
                events.getFirst(), isFullyLocked, seen, points, session == null ? null : session.getSessionKeyEnc()));
        if (isSessionDiscarded) {
            sessions.delete(deviceId);
        }
        return new LeverLock(isFullyLocked ? LockOutcome.LOCKED : LockOutcome.HALF_LOCKED, seen);
    }
}
