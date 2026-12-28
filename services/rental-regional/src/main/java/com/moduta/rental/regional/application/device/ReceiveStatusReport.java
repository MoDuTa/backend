package com.moduta.rental.regional.application.device;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.rental.regional.application.device.dto.ReceiveDeviceMessageCommand;
import com.moduta.rental.regional.application.device.dto.ReceiveDeviceMessageResult;
import com.moduta.rental.regional.domain.bike.BikeLastSeenRepository;
import com.moduta.rental.regional.domain.bike.BikeSeen;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.copy.BikeCopyRepository;
import com.moduta.rental.regional.domain.copy.StationCopyRepository;
import com.moduta.rental.regional.domain.device.DeviceCursor;
import com.moduta.rental.regional.domain.device.DeviceCursorRepository;
import com.moduta.rental.regional.domain.device.DeviceKey;
import com.moduta.rental.regional.domain.device.Position;
import com.moduta.rental.regional.domain.device.StatusReport;
import com.moduta.rental.regional.domain.device.StatusReport.BeaconId;
import com.moduta.rental.regional.domain.device.StatusReport.SeenBeacon;
import com.moduta.rental.regional.domain.device.TimeRange;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-16 단말 메시지 수신(1~4·6·7단계, 상태 보고). 자전거의 마지막 위치와 상태를 바꾸고, 함께 온 사건을 처리한다. */
@Service
@RequiredArgsConstructor
public class ReceiveStatusReport {

    private final DeviceMessageVerifier verifier;
    private final DeviceMessageReader reader;
    private final DeviceCursorRepository cursors;
    private final DeviceEventRecorder recorder;
    private final BikeCopyRepository bikes;
    private final BikeLastSeenRepository lastSeen;
    private final BikeUsageRepository usages;
    private final StationCopyRepository stations;
    private final LteFaultRelease lteFaults;
    private final DeviceAnomalies anomalies;
    private final DeploymentNames names;

    @Transactional(noRollbackFor = DeviceMessageRejectedException.class)
    public ReceiveDeviceMessageResult execute(ReceiveDeviceMessageCommand command) {
        DeviceMessage message = verifier.verify(command);
        StatusReport report = reader.readStatusReport(message);
        List<ReceivedEvent> events = reader.readEvents(message, report.eventSeqs());

        DeviceCursor cursor =
                cursors.lock(message.key(), message.bikeNo(), report.sentAt().bootNo());
        // 재부팅 전에 보낸 보고는 언제 보냈는지 모를 수 있어 보낸 시각을 쓰지 않는다
        @Nullable
        TimeRange sentAt = cursors.refineAnchor(message.key(), cursor, report.sentAt(), message.receivedAt())
                .filter(known -> cursor.isLatestBoot())
                .orElse(null);
        ReceiveDeviceMessageResult result = recorder.record(message, cursor.ackSeq(), events);
        if (bikes.lockIfCurrentKey(message.bikeNo(), message.key().bytes())) {
            apply(message, report, sentAt);
        }
        return result;
    }

    /** @param sentAt 보낸 시각. 재부팅 뒤의 메시지를 이미 받았으면 비어 있다 */
    private void apply(DeviceMessage message, StatusReport report, @Nullable TimeRange sentAt) {
        String bikeNo = message.bikeNo();
        if (sentAt != null && lastSeen.touchIfNewer(bikeNo, sentAt.to()) == 1) {
            lteFaults.releaseIfFaulty(bikeNo, sentAt.to(), message.receivedAt());
        }
        if (lastSeen.updateStatusIfNewer(toSeen(message, report)) == 0) {
            return;
        }
        // 대여가 끝나기 전에 보낸 보고가 늦게 왔을 수 있어, 확실히 이용 상태가 바뀐 뒤일 때만 본다
        if (sentAt != null && report.isOpen() && usages.hadNoRental(bikeNo, sentAt.from())) {
            anomalies.leaveUnauthorizedOpen(message, sentAt);
        }
    }

    private BikeSeen toSeen(DeviceMessage message, StatusReport report) {
        @Nullable SeenBeacon beacon = ownBeacon(report);
        @Nullable OffsetDateTime beaconSeenAt = beacon == null ? null : seenAt(message.key(), beacon);
        @Nullable BeaconId other = report.otherBeacon();
        return new BikeSeen(
                message.bikeNo(),
                message.key(),
                report.sentAt(),
                position(report, beacon),
                beacon == null || beaconSeenAt == null ? null : beacon.id().beaconId(),
                beaconSeenAt,
                other == null ? null : other.tenantId(),
                other == null ? null : other.beaconId(),
                !report.isOpen(),
                report.batteryPercent());
    }

    /** GPS가 없으면 인식한 비콘이 붙은 대여소의 좌표를 쓴다. */
    private @Nullable Position position(StatusReport report, @Nullable SeenBeacon beacon) {
        if (report.position() != null || beacon == null) {
            return report.position();
        }
        return stations.findPositionByBeacon(beacon.id().beaconId()).orElse(null);
    }

    private @Nullable SeenBeacon ownBeacon(StatusReport report) {
        @Nullable SeenBeacon beacon = report.beacon();
        String tenantId = names.tenantId().orElseThrow().value();
        return beacon != null && beacon.id().tenantId().equals(tenantId) ? beacon : null;
    }

    /** 미회수가 된 뒤의 인식만 자동 발견에 쓰므로(D-RNT-63) 이른 쪽으로 적는다. */
    private @Nullable OffsetDateTime seenAt(DeviceKey key, SeenBeacon beacon) {
        return cursors.resolve(key, beacon.seenAt()).map(TimeRange::from).orElse(null);
    }
}
