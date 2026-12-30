package com.moduta.rental.regional.application.device;

import com.moduta.rental.regional.application.rent.evidence.EvidencePass;
import com.moduta.rental.regional.application.rent.evidence.OpenEvidenceJudge;
import com.moduta.rental.regional.application.rent.evidence.OpenEvidenceJudge.Verdict;
import com.moduta.rental.regional.domain.device.DeviceCursorRepository;
import com.moduta.rental.regional.domain.device.DeviceEvent;
import com.moduta.rental.regional.domain.device.DeviceEventRepository;
import com.moduta.rental.regional.domain.device.EventHandling;
import com.moduta.rental.regional.domain.device.UnlockRecord;
import com.moduta.rental.regional.domain.device.UnlockResult;
import com.moduta.rental.regional.domain.rent.RentRequestRepository;
import com.moduta.rental.regional.domain.templock.TempUnlockRequestRepository;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 받은 사건을 판정하고 한 번만 저장한 뒤 확인 순번을 올린다(F-RNT-16 2·7단계). 부르기 전에 단말의 행과 대여 요청을 잠근다. */
@Component
@RequiredArgsConstructor
class DeviceEventRecorder {

    private final DeviceCursorRepository cursors;
    private final DeviceEventRepository deviceEvents;
    private final RentRequestRepository rentRequests;
    private final TempUnlockRequestRepository tempUnlocks;
    private final OpenEvidenceJudge openEvidences;
    private final DeviceAnomalies anomalies;

    /** 사건들이 가리키는 대여. 처리하기 전에 그 대여 요청을 모두 잠근다. */
    static Set<String> rentalIds(List<ReceivedEvent> events) {
        return events.stream()
                .flatMap(received -> Stream.ofNullable(received.event()))
                .flatMap(event -> Stream.ofNullable(event.rentalId()))
                .collect(Collectors.toCollection(HashSet::new));
    }

    /**
     * 사건을 순번대로 처리한다.
     *
     * @param ackSeq 지금 확인 순번. 이 순번까지는 이미 처리했다
     * @param events 순번 순으로 놓은 사건
     */
    RecordedEvents record(EvidencePass pass, DeviceSource source, long ackSeq, List<ReceivedEvent> events) {
        List<Long> discardedSeqs = new ArrayList<>();
        Set<Long> heldSeqs = new HashSet<>();
        Set<Long> savedSeqs = deviceEvents.findSavedSeqs(
                source.key(), events.stream().map(ReceivedEvent::eventSeq).toList());
        for (ReceivedEvent received : events) {
            @Nullable DeviceEvent event = received.event();
            if (event == null) {
                anomalies.leaveBadEventSignature(source, received.eventSeq());
                discardedSeqs.add(received.eventSeq());
                continue;
            }
            boolean isNew = event.eventSeq() > ackSeq && !savedSeqs.contains(event.eventSeq());
            Optional<String> bikeNo = findBikeNo(source, event);
            if (bikeNo.isEmpty()) {
                discardedSeqs.add(received.eventSeq());
                if (isNew) {
                    save(source, source.bikeNo(), received, event, EventHandling.NOT_OWNED);
                    anomalies.leaveNotOwned(source, event);
                }
            } else if (isNew) {
                Optional<EventHandling> handling = judge(pass, bikeNo.get(), event);
                if (handling.isPresent()) {
                    save(source, bikeNo.get(), received, event, handling.get());
                } else {
                    heldSeqs.add(received.eventSeq());
                }
            }
        }
        return new RecordedEvents(cursors.advanceAck(source.key(), ackSeq, discardedSeqs), discardedSeqs, heldSeqs);
    }

    /**
     * 사건을 판정한다. 저장하지 않고 두어야 하면 비어 있다.
     *
     * <p>반납 판정(R-RNT-09)과 임시잠금 해제(F-RNT-04)를 구현하기 전에는 그 사건을 저장하지 않는다. 확인 순번이 그 앞에서 멈춰 단말이 기록을 지우지 않고 다시
     * 보내므로, 구현한 뒤에 처리할 수 있다.
     */
    private Optional<EventHandling> judge(EvidencePass pass, String bikeNo, DeviceEvent event) {
        @Nullable String rentalId = event.rentalId();
        if (rentalId == null) {
            return Optional.of(EventHandling.RECORDED);
        }
        if (pass.isDeferred(rentalId)) {
            return Optional.empty();
        }
        return switch (event.type()) {
            case SESSION_END -> Optional.of(EventHandling.RECORDED);
            case TEMP_UNLOCK -> Optional.empty();
            case UNLOCK_EXEC -> event.isRentUnlock() ? Optional.of(judgeExecution(rentalId)) : Optional.empty();
            case UNLOCK_RESULT -> event.isRentUnlock() ? judgeUnlock(pass, bikeNo, rentalId, event) : Optional.empty();
            case LOCK_RESULT -> judgeLock(pass, rentalId, event);
        };
    }

    /** 이미 열림 증거로 확정한 대여인데 해제 결과가 없으면 이 해제 실행이 풀린 기록이다(ERD 3.18). */
    private EventHandling judgeExecution(String rentalId) {
        return rentRequests.isConfirmedByOpenEvidence(rentalId) && !deviceEvents.hasRentUnlockResult(rentalId)
                ? EventHandling.APPLIED
                : EventHandling.RECORDED;
    }

    private Optional<EventHandling> judgeUnlock(EvidencePass pass, String bikeNo, String rentalId, DeviceEvent event) {
        UnlockRecord unlock = Objects.requireNonNull(event.unlock());
        if (unlock.result() == UnlockResult.SENSOR_ERROR) {
            openEvidences.leaveSensorError(pass, rentalId, bikeNo, evidenceOf(event));
            return Optional.of(EventHandling.RECORDED);
        }
        return toHandling(openEvidences.judge(pass, rentalId, unlock.deviceNonce(), evidenceOf(event)));
    }

    /** 대여 번호가 담긴 잠금은 그 대여가 열렸었다는 증거다. 확정한 대여면 반납 판정을 기다린다. */
    private Optional<EventHandling> judgeLock(EvidencePass pass, String rentalId, DeviceEvent event) {
        Verdict verdict = openEvidences.judge(pass, rentalId, null, evidenceOf(event));
        if (verdict != Verdict.DEFERRED && !openEvidences.isConfirmed(rentalId)) {
            return Optional.of(EventHandling.RECORDED);
        }
        pass.holdLock(rentalId);
        return Optional.empty();
    }

    private static Optional<EventHandling> toHandling(Verdict verdict) {
        return switch (verdict) {
            case CONFIRMED -> Optional.of(EventHandling.APPLIED);
            case RECORDED -> Optional.of(EventHandling.RECORDED);
            case DEFERRED -> Optional.empty();
        };
    }

    private static Map<String, Object> evidenceOf(DeviceEvent event) {
        return Map.of("eventType", event.type().name(), "eventSeq", event.eventSeq());
    }

    /**
     * 사건이 일어난 자전거. 소속이 맞지 않으면 비어 있다(부록 B.1 소속 확인).
     *
     * <p>단말을 다른 자전거로 옮긴 뒤 앞 자전거의 사건이 오면 메시지를 보낸 자전거와 다르다(D-RNT-189).
     */
    private Optional<String> findBikeNo(DeviceSource source, DeviceEvent event) {
        @Nullable String rentalId = event.rentalId();
        @Nullable String requestId = event.requestId();
        if (rentalId == null) {
            return Optional.of(source.bikeNo());
        }
        return rentRequests
                .findBikeNo(rentalId, source.bikeNo(), source.key())
                .filter(bikeNo -> requestId == null
                        || requestId.equals(rentalId)
                        || tempUnlocks.existsForRental(requestId, rentalId));
    }

    private void save(
            DeviceSource source, String bikeNo, ReceivedEvent received, DeviceEvent event, EventHandling handling) {
        deviceEvents.insertIfAbsent(
                source.key(),
                bikeNo,
                event,
                cursors.resolve(source.key(), event.time()),
                received.via(),
                handling,
                source.receivedAt());
    }
}
