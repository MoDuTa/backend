package com.moduta.rental.regional.application.device;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.rental.regional.application.device.dto.ReceiveDeviceMessageCommand;
import com.moduta.rental.regional.application.device.dto.ReceiveDeviceMessageResult;
import com.moduta.rental.regional.application.rent.evidence.EvidencePass;
import com.moduta.rental.regional.application.rent.evidence.EvidencePasses;
import com.moduta.rental.regional.application.rent.evidence.NotExecutedJudge;
import com.moduta.rental.regional.domain.bike.BikeLastSeenRepository;
import com.moduta.rental.regional.domain.bike.BikeSeen;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.copy.BeaconStation;
import com.moduta.rental.regional.domain.copy.BikeCopyRepository;
import com.moduta.rental.regional.domain.copy.StationCopyRepository;
import com.moduta.rental.regional.domain.device.DeviceCursor;
import com.moduta.rental.regional.domain.device.DeviceCursorRepository;
import com.moduta.rental.regional.domain.device.DeviceKey;
import com.moduta.rental.regional.domain.device.Position;
import com.moduta.rental.regional.domain.device.StatusReport;
import com.moduta.rental.regional.domain.device.StatusReport.SeenBeacon;
import com.moduta.rental.regional.domain.device.TimeRange;
import com.moduta.rental.regional.domain.device.UnlockRecord;
import com.moduta.rental.regional.domain.rent.DecisionBasis;
import com.moduta.rental.regional.domain.rent.RentRequestRepository;
import com.moduta.rental.regional.domain.templock.TempUnlockRequestRepository;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** F-RNT-16 단말 메시지 수신(상태 보고). 자전거의 마지막 위치와 상태를 바꾸고, 함께 온 사건을 처리한다. */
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
    private final AutoFinding autoFinding;
    private final DeviceAnomalies anomalies;
    private final DeploymentNames names;
    private final RentRequestRepository rentRequests;
    private final TempUnlockRequestRepository tempUnlocks;
    private final EvidenceLocks locks;
    private final UnlockRecordJudge unlockRecords;
    private final NotExecutedJudge notExecuted;
    private final EvidencePasses passes;

    /** 자리를 다시 잡아야 하는 열림이 있으면 커밋한 뒤 중앙 rental에 묻고 처음부터 다시 훑는다. */
    public ReceiveDeviceMessageResult execute(ReceiveDeviceMessageCommand command) {
        DeviceMessage message = verifier.verify(command);
        StatusReport report = reader.readStatusReport(message);
        List<ReceivedEvent> events = reader.readEvents(message, report.eventSeqs());
        return passes.run(pass -> receive(pass, message, report, events));
    }

    private ReceiveDeviceMessageResult receive(
            EvidencePass pass, DeviceMessage message, StatusReport report, List<ReceivedEvent> events) {
        DeviceCursor cursor =
                cursors.lock(message.key(), message.bikeNo(), report.sentAt().bootNo());
        // 재부팅 전에 보낸 보고는 언제 보냈는지 모를 수 있어 보낸 시각을 쓰지 않는다
        @Nullable
        TimeRange sentAt = cursors.refineAnchor(message.key(), cursor, report.sentAt(), message.receivedAt())
                .filter(known -> cursor.isLatestBoot())
                .orElse(null);
        Optional<String> pendingId = rentRequests.findPendingId(message.bikeNo());
        Set<String> requestIds = DeviceEventRecorder.rentalIds(events);
        report.unlockRecords().forEach(unlock -> requestIds.add(unlock.requestId()));
        pendingId.ifPresent(requestIds::add);
        List<String> pendingUnlockIds = tempUnlocks.findPendingIds(message.bikeNo());
        requestIds.addAll(pendingUnlockIds);
        locks.lock(requestIds);

        RecordedEvents recorded = recorder.record(pass, message.source(), cursor.ackSeq(), events);
        // 이전 키로 온 보고는 사건만 처리한다(D-RNT-186)
        if (bikes.lockIfCurrentKey(message.bikeNo(), message.key().bytes())) {
            for (UnlockRecord unlock : report.unlockRecords()) {
                unlockRecords.judge(pass, message.source(), unlock, report.isOpen(), "STATUS_REPORT");
            }
            if (sentAt != null) {
                pendingId
                        .filter(id -> !hasExecuted(report, id))
                        .ifPresent(id -> notExecuted.judgeAbsence(
                                pass, id, message.key(), sentAt.from(), DecisionBasis.LTE_REPORT));
                pendingUnlockIds.stream()
                        .filter(id -> !hasExecuted(report, id))
                        .forEach(id -> notExecuted.judgeUnlockAbsence(pass, id, sentAt.from()));
            }
            if (!pass.willRunAgain()) {
                apply(message, report, sentAt, pass.hasDeferred());
            }
        }
        return ReceiveDeviceMessageResult.builder()
                .ackSeq(recorded.ackSeq())
                .discardedSeqs(recorded.discardedSeqs())
                .build();
    }

    private static boolean hasExecuted(StatusReport report, String requestId) {
        return report.unlockRecords().stream()
                .anyMatch(unlock -> unlock.isExecuted() && unlock.requestId().equals(requestId));
    }

    /**
     * 자전거의 마지막 값을 바꾼다.
     *
     * @param sentAt 보낸 시각. 재부팅 뒤의 메시지를 이미 받았으면 비어 있다
     * @param hasDeferred 확정을 미룬 대여가 있는지. 그 대여로 열려 있을 수 있어 무단 열림으로 보지 않는다
     */
    private void apply(DeviceMessage message, StatusReport report, @Nullable TimeRange sentAt, boolean hasDeferred) {
        String bikeNo = message.bikeNo();
        if (sentAt != null && lastSeen.touchIfNewer(bikeNo, sentAt.to()) == 1) {
            lteFaults.releaseIfFaulty(bikeNo, sentAt.to(), message.receivedAt());
        }
        BikeSeen seen = toSeen(message, report);
        if (lastSeen.updateStatusIfNewer(seen) == 0) {
            return;
        }
        // 대여가 끝나기 전에 보낸 보고가 늦게 왔을 수 있어, 확실히 이용 상태가 바뀐 뒤일 때만 본다
        if (sentAt != null && report.isOpen() && !hasDeferred && usages.hadNoRental(bikeNo, sentAt.from())) {
            anomalies.leaveUnauthorizedOpen(message.source(), sentAt);
        }
        if (sentAt != null) {
            autoFinding.judge(seen, otherSeenAt(message.key(), report));
        }
    }

    private BikeSeen toSeen(DeviceMessage message, StatusReport report) {
        @Nullable SeenBeacon beacon = ownBeacon(report);
        @Nullable OffsetDateTime beaconSeenAt = beacon == null ? null : seenAt(message.key(), beacon);
        @Nullable SeenBeacon other = report.otherBeacon();
        return new BikeSeen(
                message.bikeNo(),
                message.key(),
                report.sentAt(),
                position(report, beacon),
                beacon == null || beaconSeenAt == null ? null : beacon.id().beaconId(),
                beaconSeenAt,
                other == null ? null : other.id().tenantId(),
                other == null ? null : other.id().beaconId(),
                !report.isOpen(),
                report.batteryPercent());
    }

    /** GPS가 없으면 인식한 비콘이 붙은 대여소의 좌표를 쓴다. */
    private @Nullable Position position(StatusReport report, @Nullable SeenBeacon beacon) {
        if (report.position() != null || beacon == null) {
            return report.position();
        }
        return stations.findByBeacon(beacon.id().beaconId())
                .map(BeaconStation::position)
                .orElse(null);
    }

    private @Nullable SeenBeacon ownBeacon(StatusReport report) {
        @Nullable SeenBeacon beacon = report.beacon();
        String tenantId = names.tenantId().orElseThrow().value();
        return beacon != null && beacon.id().tenantId().equals(tenantId) ? beacon : null;
    }

    private @Nullable OffsetDateTime otherSeenAt(DeviceKey key, StatusReport report) {
        @Nullable SeenBeacon other = report.otherBeacon();
        return other == null ? null : seenAt(key, other);
    }

    /** 미회수가 된 뒤의 인식만 자동 발견에 쓰므로(D-RNT-63) 이른 쪽으로 적는다. */
    private @Nullable OffsetDateTime seenAt(DeviceKey key, SeenBeacon beacon) {
        return cursors.resolve(key, beacon.seenAt()).map(TimeRange::from).orElse(null);
    }
}
