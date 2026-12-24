package com.moduta.rental.regional.application.device;

import com.moduta.rental.regional.application.device.dto.ReceiveDeviceMessageCommand;
import com.moduta.rental.regional.application.device.dto.ReceiveDeviceMessageResult;
import com.moduta.rental.regional.domain.bike.BikeLastSeenRepository;
import com.moduta.rental.regional.domain.device.DeviceCursorRepository;
import com.moduta.rental.regional.domain.device.TimeRange;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-16 단말 메시지 수신(1·2·6·7단계, 사건). 단말이 보낸 사건을 저장하고 어디까지 처리했는지 돌려준다. */
@Service
@RequiredArgsConstructor
public class ReceiveDeviceEvents {

    private final DeviceMessageVerifier verifier;
    private final DeviceMessageReader reader;
    private final DeviceCursorRepository cursors;
    private final DeviceEventRecorder recorder;
    private final BikeLastSeenRepository lastSeen;
    private final LteFaultRelease lteFaults;

    @Transactional(noRollbackFor = DeviceMessageRejectedException.class)
    public ReceiveDeviceMessageResult execute(ReceiveDeviceMessageCommand command) {
        DeviceMessage message = verifier.verify(command);
        EventReport report = reader.readEventReport(message);
        List<ReceivedEvent> events = reader.readEvents(message, report.eventSeqs());

        long ackSeq =
                cursors.lock(message.key(), message.bikeNo(), report.sentAt().bootNo());
        TimeRange sentAt = cursors.narrowAnchor(message.key(), report.sentAt(), message.receivedAt());
        ReceiveDeviceMessageResult result = recorder.record(message, ackSeq, events);
        if (message.isCurrentKey() && lastSeen.touchIfNewer(message.bikeNo(), sentAt.to()) == 1) {
            lteFaults.releaseIfFaulty(message.bikeNo(), message.receivedAt());
        }
        return result;
    }
}
