package com.moduta.simulator.application.device;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.simulator.application.device.DeviceLocker.SettledDevice;
import com.moduta.simulator.application.port.DeviceMessagePort;
import com.moduta.simulator.config.BleProperties;
import com.moduta.simulator.domain.anomaly.AnomalyType;
import com.moduta.simulator.domain.device.BeaconSighting;
import com.moduta.simulator.domain.device.DeviceEvent;
import com.moduta.simulator.domain.device.DeviceSession;
import com.moduta.simulator.domain.device.DeviceSessionRepository;
import com.moduta.simulator.domain.device.DueReport;
import com.moduta.simulator.domain.device.PendingEventRepository;
import com.moduta.simulator.domain.device.SignedValue;
import com.moduta.simulator.domain.device.UnlockAttemptRepository;
import com.moduta.simulator.domain.device.VirtualDevice;
import com.moduta.simulator.domain.device.VirtualDeviceRepository;
import com.moduta.simulator.domain.device.VirtualLocation;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-SIM-10 상태 보고 보내기. 가상 단말 하나의 지금 값으로 상태 보고를 만들어 rental에 보내고, 함께 실은 사건을 확인받은 순번까지 지운다.
 *
 * <p>보내지 못해도 다시 보내지 않는다. 다음 주기에 그때의 값으로 새로 만든다(E3). 사건은 S1이 따로 다시 보낸다.
 */
@Service
@RequiredArgsConstructor
public class SendStatusReport {

    private record Report(
            String tenantId,
            String bikeNo,
            String deviceKey,
            SignedValue message,
            List<SignedValue> events,
            OffsetDateTime reportedAt) {}

    /** API-RNT-12가 한 번에 받는 사건 수 */
    private static final int MAX_EVENTS = 100;
    /** 해제 기록을 싣는 기간 */
    private static final int UNLOCK_RECORD_DAYS = 1;

    private final DeviceLocker deviceLocker;
    private final BeaconScanner beacons;
    private final GpsSensor gps;
    private final DeviceSessionRepository sessions;
    private final UnlockAttemptRepository attempts;
    private final PendingEventRepository pendingEvents;
    private final VirtualDeviceRepository devices;
    private final DeviceEventLog eventLog;
    private final DeviceSigner signer;
    private final BleProperties ble;
    private final DeviceMessagePort rental;
    private final TransactionTemplate transaction;

    /**
     * 상태 보고를 한 번 보낸다.
     *
     * @param due 보고할 때가 되어 집은 단말
     * @return 보내지 못한 지자체와 까닭. 보냈거나 보낼 것이 없었으면 null
     */
    public @Nullable String execute(DueReport due) {
        String deviceId = due.deviceId();
        Optional<Report> prepared = Objects.requireNonNull(transaction.execute(status -> prepare(due)));
        if (prepared.isEmpty()) {
            return null;
        }
        Report report = prepared.get();
        long ackSeq;
        try {
            ackSeq = rental.sendStatusReport(report.bikeNo(), report.deviceKey(), report.message(), report.events());
        } catch (RemoteCallException e) {
            return report.tenantId() + " " + e.getMessage();
        }
        // 보내는 사이 식별번호를 뗐어도 반영한다. 순번은 자전거가 아니라 단말에 붙는다
        transaction.executeWithoutResult(status -> {
            eventLog.acknowledge(deviceId, report.tenantId(), ackSeq);
            devices.recordReport(deviceId, report.reportedAt());
        });
        return null;
    }

    /** 식별번호를 뗐거나 다른 자전거에 이었거나 LTE 끊김 재현이면(E1) 비어 있다. LTE가 끊겨도 도착과 비콘 인식은 그대로 반영한다. */
    private Optional<Report> prepare(DueReport due) {
        String deviceId = due.deviceId();
        SettledDevice settled = deviceLocker.lock(deviceId);
        if (settled == null) {
            return Optional.empty();
        }
        LockedCandidate locked = settled.locked();
        VirtualDevice device = locked.device();
        VirtualLocation location = settled.location();
        OffsetDateTime now = settled.now();
        BeaconSighting recent = beacons.scan(device, location, now)
                .orRecent(location.getRecentBeacons())
                .seenSince(device.getBootedAt());
        // 집은 뒤에 이어진 자전거는 자기 차례에 보고한다. 배포 설정에서 뺀 지자체의 자전거일 수도 있다
        if (locked.has(AnomalyType.LTE_DOWN) || !device.getBikeNo().equals(due.bikeNo())) {
            return Optional.empty();
        }
        DeviceSession session = sessions.find(deviceId);
        List<DeviceEvent> events = pendingEvents.findOldest(deviceId, device.getTenantId(), MAX_EVENTS);
        byte[] body = DeviceMessages.bytes(DeviceMessages.statusReport(
                device,
                session != null && session.getSessionKeyEnc() != null,
                gps.measureForReport(locked, location, now),
                attempts.findRecent(deviceId, now.minusDays(UNLOCK_RECORD_DAYS)),
                recent,
                ble.rssi(),
                events,
                now));
        return Optional.of(new Report(
                device.getTenantId(),
                device.getBikeNo(),
                Base64.getEncoder().encodeToString(device.getPublicKey()),
                signer.sign(device, body),
                events.stream().map(DeviceEvent::getSigned).toList(),
                now));
    }
}
