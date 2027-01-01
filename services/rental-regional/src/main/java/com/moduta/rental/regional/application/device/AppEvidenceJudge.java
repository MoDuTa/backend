package com.moduta.rental.regional.application.device;

import com.moduta.rental.regional.application.device.dto.EvidenceResult;
import com.moduta.rental.regional.application.rent.evidence.EvidencePass;
import com.moduta.rental.regional.application.rent.evidence.EvidencePasses;
import com.moduta.rental.regional.application.rent.evidence.NotExecutedJudge;
import com.moduta.rental.regional.domain.bike.BikeLastSeenRepository;
import com.moduta.rental.regional.domain.copy.BikeCopyRepository;
import com.moduta.rental.regional.domain.device.DeviceCursor;
import com.moduta.rental.regional.domain.device.DeviceCursorRepository;
import com.moduta.rental.regional.domain.device.DeviceKey;
import com.moduta.rental.regional.domain.device.DeviceResponse;
import com.moduta.rental.regional.domain.device.DeviceTime;
import com.moduta.rental.regional.domain.device.NotExecutedProof;
import com.moduta.rental.regional.domain.device.TimeRange;
import com.moduta.rental.regional.domain.device.UnlockRecord;
import com.moduta.rental.regional.domain.device.UnlockResult;
import com.moduta.rental.regional.domain.permit.PermitPurpose;
import com.moduta.rental.regional.domain.permit.PermitToken;
import com.moduta.rental.regional.domain.permit.PermitTokenRepository;
import com.moduta.rental.regional.domain.rent.DecisionBasis;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 앱이 함께 전달한 증거를 한 번에 판정한다(S2 3~5단계). 사건은 증거에 담긴 순서가 아니라 단말의 순번 순으로 처리한다. */
@Component
@RequiredArgsConstructor
class AppEvidenceJudge {

    private final EvidencePasses passes;
    private final DeviceCursorRepository cursors;
    private final EvidenceLocks locks;
    private final PermitTokenRepository tokens;
    private final DeviceEventRecorder recorder;
    private final UnlockRecordJudge unlockRecords;
    private final NotExecutedJudge notExecuted;
    private final BikeCopyRepository bikes;
    private final BikeLastSeenRepository lastSeen;
    private final DeviceAnomalies anomalies;

    /**
     * 승인 요청에 실린 단말 응답을 판정할 때만 쓰는 값.
     *
     * @param purpose 무엇을 푸는 승인인지
     * @param requestId 승인하는 대여 요청이나 임시잠금 해제 요청
     * @param isBeforeDeadline 시도 마감 전에 받았는지. 마감 전이면 실행 기록이 없어도 실패로 보지 않는다(D-RNT-217)
     */
    record Approval(DeviceResponse.Purpose purpose, String requestId, boolean isBeforeDeadline) {}

    /**
     * 한 단말이 서명한 증거
     *
     * @param isCurrent 지금 자전거에 달린 단말인지
     */
    private record DeviceEvidences(DeviceSource source, boolean isCurrent, List<ReadEvidence> evidences) {}

    /**
     * 증거마다의 접수 결과를 {@code clientRef}로 돌려준다.
     *
     * <p>단말마다 따로 커밋하면 앞 단말의 잠금만 보고 요금을 줄인 뒤 되돌릴 수 없으므로(D-RNT-181), 모든 단말의 증거를 한 트랜잭션에서 기록한다.
     *
     * @param bikeNo 앱이 증거를 받은 자전거
     */
    Map<String, EvidenceResult> judge(
            String bikeNo, OffsetDateTime receivedAt, List<ReadEvidence> evidences, @Nullable Approval approval) {
        if (evidences.isEmpty()) {
            return Map.of();
        }
        List<DeviceEvidences> devices = groupByDevice(bikeNo, receivedAt, evidences);
        return passes.run(pass -> judge(pass, devices, approval));
    }

    /**
     * 신고를 접수하고, 접수했으면 함께 온 세션 종료 증거를 같은 트랜잭션에서 판정한다(F-RNT-06 5단계, ERD 3.21).
     *
     * <p>증거에 담긴 잠금으로 대여가 반납되면 신고할 대여가 없어지므로 신고부터 접수한다.
     *
     * @param intake 단말, 대여 요청, 대여를 잠근 뒤에 부른다. 다시 훑으면 여러 번 부른다
     * @param isAccepted 신고를 접수했는지
     */
    <T> T judgeAfterIntake(
            String bikeNo,
            OffsetDateTime receivedAt,
            ReadEvidence evidence,
            Supplier<T> intake,
            Predicate<T> isAccepted) {
        List<DeviceEvidences> devices = groupByDevice(bikeNo, receivedAt, List.of(evidence));
        return passes.run(pass -> {
            Map<DeviceKey, DeviceCursor> locked = lockCursors(devices);
            lockRentals(devices);
            T result = intake.get();
            if (isAccepted.test(result)) {
                judgeLocked(pass, devices, locked, null);
            }
            return result;
        });
    }

    /** 단말이 바뀌었으면 새 단말의 사건이 뒤다(부록 B.1). */
    private List<DeviceEvidences> groupByDevice(
            String bikeNo, OffsetDateTime receivedAt, List<ReadEvidence> evidences) {
        return evidences.stream().collect(Collectors.groupingBy(ReadEvidence::key)).entrySet().stream()
                .map(entry -> new DeviceEvidences(
                        new DeviceSource(bikeNo, entry.getKey(), receivedAt),
                        bikes.isCurrentKey(bikeNo, entry.getKey().bytes()),
                        entry.getValue()))
                .sorted(Comparator.comparing(DeviceEvidences::isCurrent))
                .toList();
    }

    private Map<String, EvidenceResult> judge(
            EvidencePass pass, List<DeviceEvidences> devices, @Nullable Approval approval) {
        Map<DeviceKey, DeviceCursor> locked = lockCursors(devices);
        if (approval != null) {
            devices.forEach(device -> device.evidences()
                    .forEach(evidence -> refineAnchor(device.source(), evidence.response(), approval)));
        }
        lockRentals(devices);
        return judgeLocked(pass, devices, locked, approval);
    }

    /** 단말, 대여 요청, 대여를 잠근 뒤에 부른다. */
    private Map<String, EvidenceResult> judgeLocked(
            EvidencePass pass,
            List<DeviceEvidences> devices,
            Map<DeviceKey, DeviceCursor> locked,
            @Nullable Approval approval) {
        Map<String, EvidenceResult> results = new LinkedHashMap<>();
        for (DeviceEvidences device : devices) {
            DeviceCursor cursor =
                    Objects.requireNonNull(locked.get(device.source().key()));
            results.putAll(judge(pass, device, cursor.ackSeq(), approval));
        }
        if (!pass.willRunAgain()) {
            devices.forEach(this::touchLocated);
        }
        return results;
    }

    private void lockRentals(List<DeviceEvidences> devices) {
        locks.lock(devices.stream()
                .flatMap(device -> device.evidences().stream())
                .flatMap(ReadEvidence::requestIds)
                .collect(Collectors.toSet()));
    }

    /** 두 단말의 증거를 함께 보낸 요청끼리 서로 막히지 않게 키 순으로 잠근다. */
    private Map<DeviceKey, DeviceCursor> lockCursors(List<DeviceEvidences> devices) {
        Map<DeviceKey, DeviceCursor> locked = new HashMap<>();
        devices.stream()
                .sorted(Comparator.comparing(device -> device.source().key().toString()))
                .forEach(device -> {
                    DeviceSource source = device.source();
                    long bootNo = device.evidences().stream()
                            .flatMap(ReadEvidence::times)
                            .mapToLong(DeviceTime::bootNo)
                            .max()
                            .orElseThrow();
                    locked.put(source.key(), cursors.lock(source.key(), source.bikeNo(), bootNo));
                });
        return locked;
    }

    private Map<String, EvidenceResult> judge(
            EvidencePass pass, DeviceEvidences device, long ackSeq, @Nullable Approval approval) {
        TreeMap<Long, ReceivedEvent> events = new TreeMap<>();
        device.evidences().stream()
                .flatMap(evidence -> evidence.events().stream())
                .forEach(event -> events.putIfAbsent(event.eventSeq(), event));
        RecordedEvents recorded = recorder.record(pass, device.source(), ackSeq, new ArrayList<>(events.values()));

        Map<String, EvidenceResult> results = new LinkedHashMap<>();
        for (ReadEvidence evidence : device.evidences()) {
            results.put(evidence.clientRef(), judge(pass, device.source(), evidence, recorded, approval));
        }
        return results;
    }

    private EvidenceResult judge(
            EvidencePass pass,
            DeviceSource source,
            ReadEvidence evidence,
            RecordedEvents recorded,
            @Nullable Approval approval) {
        EvidenceResult result = resultOf(evidence.events(), recorded);
        DeviceResponse response = evidence.response();
        if (response != null) {
            EvidenceResult judged = judgeResponse(pass, source, response, approval);
            return result == EvidenceResult.DEFERRED || judged == EvidenceResult.ACCEPTED ? result : judged;
        }
        NotExecutedProof proof = evidence.proof();
        if (proof != null && !notExecuted.judgeRefusal(pass, proof)) {
            anomalies.leaveNotOwnedRequest(source, proof.requestId());
            return EvidenceResult.DISCARDED;
        }
        return result;
    }

    /** 하나라도 미루면 묶음 전체를 미룬다. 버린 사건이 섞였으면 나머지를 처리했으므로 접수로 답한다. */
    private static EvidenceResult resultOf(List<ReceivedEvent> events, RecordedEvents recorded) {
        if (events.stream().anyMatch(event -> recorded.heldSeqs().contains(event.eventSeq()))) {
            return EvidenceResult.DEFERRED;
        }
        boolean isAllDiscarded = !events.isEmpty()
                && events.stream().allMatch(event -> recorded.discardedSeqs().contains(event.eventSeq()));
        return isAllDiscarded ? EvidenceResult.DISCARDED : EvidenceResult.ACCEPTED;
    }

    private EvidenceResult judgeResponse(
            EvidencePass pass, DeviceSource source, DeviceResponse response, @Nullable Approval approval) {
        // 세션 종료 증거는 토큰 없이 만들므로 담긴 사건의 소속만 본다(D-RNT-165)
        if (response.purpose() == DeviceResponse.Purpose.SESSION_END) {
            return EvidenceResult.ACCEPTED;
        }
        List<PermitToken> issued = tokens.findAll(response.requestId()).stream()
                .filter(token -> token.bikeNo().equals(response.bikeNo())
                        && token.purpose().name().equals(response.purpose().name()))
                .toList();
        if (!response.bikeNo().equals(source.bikeNo()) || issued.isEmpty()) {
            anomalies.leaveNotOwnedRequest(source, response.requestId());
            return EvidenceResult.DISCARDED;
        }
        return switch (response.purpose()) {
            case RENT, TEMP_UNLOCK -> judgeUnlockResponse(pass, source, response, issued, approval);
            case STATUS_CHECK, SESSION_END -> EvidenceResult.ACCEPTED;
        };
    }

    private EvidenceResult judgeUnlockResponse(
            EvidencePass pass,
            DeviceSource source,
            DeviceResponse response,
            List<PermitToken> issued,
            @Nullable Approval approval) {
        UnlockRecord unlock = response.unlock();
        if (!unlockRecords.judge(pass, source, unlock, response.isOpen(), "DEVICE_RESPONSE")) {
            return EvidenceResult.DEFERRED;
        }
        boolean isRetrying = approval != null && approval.isBeforeDeadline();
        boolean isAbsent =
                unlock.isExecuted() ? unlock.result() == UnlockResult.NONE && !response.isOpen() : !isRetrying;
        if (isAbsent) {
            findToken(issued, response).ifPresent(token -> judgeAbsence(pass, source, token));
        }
        return EvidenceResult.ACCEPTED;
    }

    private void judgeAbsence(EvidencePass pass, DeviceSource source, PermitToken answered) {
        String requestId = answered.requestId();
        if (answered.purpose() == PermitPurpose.TEMP_UNLOCK) {
            notExecuted.judgeUnlockAbsence(pass, requestId, answered.tokenIssuedAt());
        } else {
            notExecuted.judgeAbsence(
                    pass, requestId, source.key(), answered.tokenIssuedAt(), DecisionBasis.NOT_EXECUTED);
        }
    }

    /** 승인하는 요청의 토큰에 답한 것이 확실할 때만 시각 기준점을 좁힌다(R-RNT-06). */
    private void refineAnchor(DeviceSource source, @Nullable DeviceResponse response, Approval approval) {
        if (response == null
                || response.purpose() != approval.purpose()
                || !response.requestId().equals(approval.requestId())
                || !response.bikeNo().equals(source.bikeNo())) {
            return;
        }
        findToken(tokens.findAll(response.requestId()), response)
                .ifPresent(token -> cursors.refineAnchorByApproval(
                        source.key(), response.sentAt(), token.tokenIssuedAt(), source.receivedAt()));
    }

    private static Optional<PermitToken> findToken(List<PermitToken> issued, DeviceResponse response) {
        Integer issueNo = response.issueNo();
        return issued.stream()
                .filter(token -> issueNo != null && token.issueNo() == issueNo)
                .findFirst();
    }

    private void touchLocated(DeviceEvidences device) {
        DeviceSource source = device.source();
        if (!bikes.lockIfCurrentKey(source.bikeNo(), source.key().bytes())) {
            return;
        }
        device.evidences().stream()
                .flatMap(ReadEvidence::times)
                .flatMap(time -> cursors.resolve(source.key(), time).stream())
                .map(TimeRange::to)
                .max(Comparator.<OffsetDateTime>naturalOrder())
                // 기준점이 늦게 온 메시지로 잡혀 있으면 계산한 시각이 받은 때보다 늦을 수 있다
                .map(seenAt -> seenAt.isAfter(source.receivedAt()) ? source.receivedAt() : seenAt)
                .ifPresent(seenAt -> lastSeen.touchLocatedIfNewer(source.bikeNo(), seenAt));
    }
}
