package com.moduta.rental.regional.application.device;

import com.moduta.rental.regional.application.device.dto.ReceiveDeviceMessageResult;
import com.moduta.rental.regional.domain.device.DeviceCursorRepository;
import com.moduta.rental.regional.domain.device.DeviceEvent;
import com.moduta.rental.regional.domain.device.DeviceEventRepository;
import com.moduta.rental.regional.domain.device.DeviceEventType;
import com.moduta.rental.regional.domain.device.EventHandling;
import com.moduta.rental.regional.domain.rent.RentRequestRepository;
import com.moduta.rental.regional.domain.templock.TempUnlockRequestRepository;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 메시지에 실린 사건을 한 번만 저장하고 확인 순번을 올린다(F-RNT-16 2·7단계). 부르기 전에 단말의 행을 잠근다. */
@Component
@RequiredArgsConstructor
class DeviceEventRecorder {

    private final DeviceCursorRepository cursors;
    private final DeviceEventRepository deviceEvents;
    private final RentRequestRepository rentRequests;
    private final TempUnlockRequestRepository tempUnlocks;
    private final DeviceAnomalies anomalies;

    /**
     * @param ackSeq 지금 확인 순번. 이 순번까지는 이미 처리했다
     * @param events 순번 순으로 놓은 사건
     */
    ReceiveDeviceMessageResult record(DeviceMessage message, long ackSeq, List<ReceivedEvent> events) {
        List<Long> discardedSeqs = new ArrayList<>();
        for (ReceivedEvent received : events) {
            @Nullable DeviceEvent event = received.event();
            if (event == null) {
                anomalies.leaveBadEventSignature(message, received.eventSeq());
                discardedSeqs.add(received.eventSeq());
            } else if (!isOwned(message.bikeNo(), event)) {
                discardedSeqs.add(received.eventSeq());
                if (event.eventSeq() > ackSeq && save(message, event, EventHandling.NOT_OWNED)) {
                    anomalies.leaveNotOwned(message, event);
                }
            } else if (event.eventSeq() > ackSeq && !needsJudgement(event)) {
                save(message, event, EventHandling.RECORDED);
            }
        }
        return ReceiveDeviceMessageResult.builder()
                .ackSeq(cursors.advanceAck(message.key(), ackSeq, discardedSeqs))
                .discardedSeqs(discardedSeqs)
                .build();
    }

    /**
     * 대여나 반납의 판정이 필요한 사건인지.
     *
     * <p>판정(R-RNT-04·05·09, F-RNT-04)을 구현하기 전에는 저장하지 않는다. 확인 순번이 그 앞에서 멈춰 단말이 기록을 지우지 않고 다시 보내므로, 판정을 구현한 뒤에
     * 처리할 수 있다.
     */
    private static boolean needsJudgement(DeviceEvent event) {
        return event.rentalId() != null && event.type() != DeviceEventType.SESSION_END;
    }

    /** 사건의 대여와 요청이 그 자전거의 것인지(부록 B.1 소속 확인) */
    private boolean isOwned(String bikeNo, DeviceEvent event) {
        @Nullable String rentalId = event.rentalId();
        @Nullable String requestId = event.requestId();
        if (rentalId == null) {
            return true;
        }
        return rentRequests.existsOnBike(rentalId, bikeNo)
                && (requestId == null
                        || requestId.equals(rentalId)
                        || tempUnlocks.existsForRental(requestId, rentalId));
    }

    private boolean save(DeviceMessage message, DeviceEvent event, EventHandling handling) {
        return deviceEvents.insertIfAbsent(
                        message.key(),
                        message.bikeNo(),
                        event,
                        cursors.resolve(message.key(), event.time()),
                        handling,
                        message.receivedAt())
                == 1;
    }
}
