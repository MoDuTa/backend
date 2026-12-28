package com.moduta.simulator.application.device;

import com.moduta.common.core.deployment.ModutaProperties;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.simulator.application.port.DeviceMessagePort;
import com.moduta.simulator.domain.anomaly.AnomalySettingRepository;
import com.moduta.simulator.domain.anomaly.AnomalyType;
import com.moduta.simulator.domain.device.DeviceEvent;
import com.moduta.simulator.domain.device.PendingEventRepository;
import com.moduta.simulator.domain.device.SignedValue;
import com.moduta.simulator.domain.device.VirtualDevice;
import com.moduta.simulator.domain.device.VirtualDeviceRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * S1 사건 기록 보내기(2·3단계). 가상 단말 하나의 미전송 사건을 rental에 보내고 확인받은 순번까지 지운다.
 *
 * <p>LTE 끊김 재현이면 보내지 않는다(E1). 확인받지 못하면 사건이 그대로 남아 1분 뒤 다시 보낸다(E2). 두 번 보내도 rental이 한 번만 처리한다.
 */
@Service
@RequiredArgsConstructor
public class SendEvents {

    /** 이 가상 단말의 사건을 남겼다. 커밋한 뒤에 바로 보낸다. */
    public record Requested(String deviceId) {}

    private record Report(
            String tenantId,
            String bikeNo,
            String deviceKey,
            SignedValue message,
            List<SignedValue> events,
            long firstEventSeq) {}

    /** API-RNT-11이 한 번에 받는 사건 수 */
    private static final int MAX_EVENTS = 100;
    /** 밀린 사건이 많은 단말 하나가 다른 단말의 차례를 오래 막지 않게 한다. 남은 것은 다음 주기에 보낸다. */
    private static final int MAX_ROUNDS = 10;

    private final VirtualDeviceRepository devices;
    private final PendingEventRepository pendingEvents;
    private final AnomalySettingRepository anomalySettings;
    private final DeviceEventLog eventLog;
    private final DeviceSigner signer;
    private final DeviceMessagePort rental;
    private final ModutaProperties deployment;
    private final DatabaseTime databaseTime;
    private final TransactionTemplate transaction;

    /**
     * 미전송 사건이 없어질 때까지 순번 순으로 보낸다.
     *
     * @return 확인받지 못한 지자체와 까닭. 다 확인받았거나 보낼 것이 없었으면 null
     */
    public @Nullable String execute(String deviceId) {
        for (int round = 0; round < MAX_ROUNDS; round++) {
            Optional<Report> prepared = Objects.requireNonNull(transaction.execute(status -> prepare(deviceId)));
            if (prepared.isEmpty()) {
                return null;
            }
            Report report = prepared.get();
            long ackSeq;
            try {
                ackSeq = rental.sendEvents(report.bikeNo(), report.deviceKey(), report.message(), report.events());
            } catch (RemoteCallException e) {
                return report.tenantId() + " " + e.getMessage();
            }
            if (!Boolean.TRUE.equals(transaction.execute(status -> applyAck(deviceId, report, ackSeq)))) {
                return report.tenantId() + " rental의 확인 순번이 나아가지 않음";
            }
        }
        return null;
    }

    /**
     * 보낼 것이 없으면 비어 있다. 상태를 바꾸지 않으므로 단말 행을 잠그지 않는다.
     *
     * <p>배포 설정에서 뺀 지자체의 단말은 사건을 남겨 두고 보내지 않는다. 1분 주기 말고도 바로 보내기와 식별번호를 떼기 전 보내기가 있어 여기서 확인한다.
     */
    private Optional<Report> prepare(String deviceId) {
        VirtualDevice device = devices.findLinked(deviceId);
        if (device == null
                || !deployment.tenants().contains(device.getTenantId())
                || anomalySettings.findDeviceAnomalies(deviceId).contains(AnomalyType.LTE_DOWN)) {
            return Optional.empty();
        }
        List<DeviceEvent> events = pendingEvents.findOldest(deviceId, device.getTenantId(), MAX_EVENTS);
        if (events.isEmpty()) {
            return Optional.empty();
        }
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        return Optional.of(new Report(
                device.getTenantId(),
                device.getBikeNo(),
                Base64.getEncoder().encodeToString(device.getPublicKey()),
                signer.sign(device, DeviceMessages.bytes(DeviceMessages.eventReport(device, events, now))),
                events.stream().map(DeviceEvent::getSigned).toList(),
                events.getFirst().getEventSeq()));
    }

    /**
     * 확인 순번을 반영한다. 보내는 사이 식별번호를 뗐어도 반영한다. 순번은 자전거가 아니라 단말에 붙는다.
     *
     * @return 미전송 사건이 줄었는지. 다른 pod가 먼저 확인받아 지웠어도 줄어든 것이다
     */
    private boolean applyAck(String deviceId, Report report, long ackSeq) {
        return eventLog.acknowledge(deviceId, report.tenantId(), ackSeq)
                || pendingEvents.findOldest(deviceId, report.tenantId(), 1).stream()
                        .noneMatch(event -> event.getEventSeq() == report.firstEventSeq());
    }
}
