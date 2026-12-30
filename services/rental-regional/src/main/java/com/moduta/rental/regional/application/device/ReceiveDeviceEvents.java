package com.moduta.rental.regional.application.device;

import com.moduta.rental.regional.application.device.dto.ReceiveDeviceMessageCommand;
import com.moduta.rental.regional.application.device.dto.ReceiveDeviceMessageResult;
import com.moduta.rental.regional.application.rent.evidence.EvidencePass;
import com.moduta.rental.regional.application.rent.evidence.EvidencePasses;
import com.moduta.rental.regional.domain.bike.BikeLastSeenRepository;
import com.moduta.rental.regional.domain.copy.BikeCopyRepository;
import com.moduta.rental.regional.domain.device.DeviceCursor;
import com.moduta.rental.regional.domain.device.DeviceCursorRepository;
import com.moduta.rental.regional.domain.device.TimeRange;
import com.moduta.rental.regional.domain.rent.RentRequestRepository;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** F-RNT-16 단말 메시지 수신(1·2·6·7단계, 사건). 단말이 보낸 사건을 판정해 저장하고 어디까지 처리했는지 돌려준다. */
@Service
@RequiredArgsConstructor
public class ReceiveDeviceEvents {

    private final DeviceMessageVerifier verifier;
    private final DeviceMessageReader reader;
    private final DeviceCursorRepository cursors;
    private final RentRequestRepository rentRequests;
    private final DeviceEventRecorder recorder;
    private final BikeCopyRepository bikes;
    private final BikeLastSeenRepository lastSeen;
    private final LteFaultRelease lteFaults;
    private final EvidencePasses passes;

    /** 자리를 다시 잡아야 하는 열림이 있으면 커밋한 뒤 중앙 rental에 묻고 처음부터 다시 훑는다. */
    public ReceiveDeviceMessageResult execute(ReceiveDeviceMessageCommand command) {
        DeviceMessage message = verifier.verify(command);
        EventReport report = reader.readEventReport(message);
        List<ReceivedEvent> events = reader.readEvents(message, report.eventSeqs());
        return passes.run(pass -> receive(pass, message, report, events));
    }

    private ReceiveDeviceMessageResult receive(
            EvidencePass pass, DeviceMessage message, EventReport report, List<ReceivedEvent> events) {
        DeviceCursor cursor =
                cursors.lock(message.key(), message.bikeNo(), report.sentAt().bootNo());
        Optional<TimeRange> sentAt = cursors.refineAnchor(message.key(), cursor, report.sentAt(), message.receivedAt());
        rentRequests.lockAll(DeviceEventRecorder.rentalIds(events));
        RecordedEvents recorded = recorder.record(pass, message.source(), cursor.ackSeq(), events);
        // 재부팅 전에 보낸 메시지는 언제 보냈는지 모를 수 있어 확인 시각에 쓰지 않는다
        if (!pass.willRunAgain()
                && cursor.isLatestBoot()
                && bikes.lockIfCurrentKey(message.bikeNo(), message.key().bytes())) {
            OffsetDateTime seenAt = sentAt.orElseThrow().to();
            if (lastSeen.touchIfNewer(message.bikeNo(), seenAt) == 1) {
                lteFaults.releaseIfFaulty(message.bikeNo(), seenAt, message.receivedAt());
            }
        }
        return ReceiveDeviceMessageResult.builder()
                .ackSeq(recorded.ackSeq())
                .discardedSeqs(recorded.discardedSeqs())
                .build();
    }
}
