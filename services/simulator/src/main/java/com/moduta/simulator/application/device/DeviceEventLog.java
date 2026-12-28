package com.moduta.simulator.application.device;

import com.moduta.simulator.domain.device.DeviceEvent;
import com.moduta.simulator.domain.device.DeviceEventType;
import com.moduta.simulator.domain.device.PendingEventRepository;
import com.moduta.simulator.domain.device.VirtualDevice;
import com.moduta.simulator.domain.device.VirtualDeviceRepository;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ObjectNode;

/** S1 사건 기록 보내기(1단계 남기기, 3단계 확인 순번 반영). 가상 단말의 행을 잠근 트랜잭션 안에서 부른다. */
@Component
@RequiredArgsConstructor
class DeviceEventLog {

    /** 확인받지 못한 사건을 다시 보낼 때까지 기다리는 시간(S1 E2) */
    private static final int RESEND_MINUTES = 1;

    /** 순번과 서명을 붙이기 전의 사건. 대여 없이 열린 단말을 잠갔으면 대여 번호가 없다. */
    record Draft(
            DeviceEventType eventType,
            @Nullable String rentalId,
            @Nullable String requestId,
            ObjectNode content) {}

    private final VirtualDeviceRepository devices;
    private final PendingEventRepository pendingEvents;
    private final DeviceSigner signer;
    private final ApplicationEventPublisher events;

    /** 다음 순번부터 차례로 붙여 서명한다. 아직 저장하지 않는다. */
    List<DeviceEvent> sign(LockedCandidate candidate, OffsetDateTime now, Draft... drafts) {
        VirtualDevice device = candidate.device();
        List<DeviceEvent> signed = new ArrayList<>();
        for (Draft draft : drafts) {
            long eventSeq = device.getLastEventSeq() + signed.size() + 1;
            long elapsedMs = device.elapsedMsAt(now);
            ObjectNode body = DeviceMessages.event(
                    eventSeq,
                    draft.eventType(),
                    draft.rentalId(),
                    draft.requestId(),
                    device.getBootNo(),
                    elapsedMs,
                    draft.content());
            signed.add(DeviceEvent.builder()
                    .deviceId(device.getDeviceId())
                    .eventSeq(eventSeq)
                    .tenantId(device.getTenantId())
                    .eventType(draft.eventType())
                    .rentalId(draft.rentalId())
                    .requestId(draft.requestId())
                    .bootNo(device.getBootNo())
                    .elapsedMs(elapsedMs)
                    .signed(signer.sign(candidate, DeviceMessages.bytes(body)))
                    .occurredAt(now)
                    .build());
        }
        return signed;
    }

    /** 미전송 사건으로 남기고, 커밋한 뒤 바로 보내게 한다. 보내지 못해도 1분 뒤부터 다시 보낸다. */
    void append(List<DeviceEvent> signed, OffsetDateTime now) {
        signed.forEach(pendingEvents::insert);
        DeviceEvent last = signed.getLast();
        devices.advanceEventSeq(last.getDeviceId(), last.getEventSeq(), now.plusMinutes(RESEND_MINUTES));
        events.publishEvent(new SendEvents.Requested(last.getDeviceId()));
    }

    /**
     * rental이 확인한 순번까지 그 지자체의 미전송 사건을 지운다.
     *
     * <p>확인 순번은 지자체의 rental마다 따로 센다. 다른 지자체에서 더 큰 순번을 받은 뒤에 돌아왔을 수 있어, 마지막 확인 순번보다 작아도 지울 사건이 있으면 지운다.
     *
     * @param tenantId 확인한 rental의 지자체
     * @return 확인 순번이 나아갔거나 사건을 지웠는지. 늦게 온 작은 순번이면 아무것도 바꾸지 않는다
     */
    boolean acknowledge(String deviceId, String tenantId, long ackSeq) {
        int advanced = devices.acknowledgeIfHigher(deviceId, ackSeq);
        int deleted = pendingEvents.deleteUpTo(deviceId, tenantId, ackSeq);
        if (advanced + deleted == 0) {
            return false;
        }
        devices.stopSendingIfNothingPending(deviceId);
        return true;
    }
}
