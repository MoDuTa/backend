package com.moduta.rental.regional.application.device;

import com.moduta.rental.regional.application.device.dto.EvidenceResult;
import com.moduta.rental.regional.application.rent.evidence.EvidencePass;
import com.moduta.rental.regional.application.rent.evidence.EvidencePasses;
import com.moduta.rental.regional.application.rent.evidence.NotExecutedJudge;
import com.moduta.rental.regional.domain.bike.BikeLastSeenRepository;
import com.moduta.rental.regional.domain.copy.BikeCopyRepository;
import com.moduta.rental.regional.domain.device.DeviceCursor;
import com.moduta.rental.regional.domain.device.DeviceCursorRepository;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 같은 단말이 서명한 증거를 한 번에 판정한다(S2 3~5단계). 사건은 증거에 담긴 순서가 아니라 단말의 순번 순으로 처리한다. */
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

    /** 증거마다의 접수 결과를 {@code clientRef}로 돌려준다. */
    Map<String, EvidenceResult> judge(DeviceSource source, List<ReadEvidence> evidences, @Nullable Approval approval) {
        return passes.run(pass -> judge(pass, source, evidences, approval));
    }

    private Map<String, EvidenceResult> judge(
            EvidencePass pass, DeviceSource source, List<ReadEvidence> evidences, @Nullable Approval approval) {
        long bootNo = evidences.stream()
                .flatMap(ReadEvidence::times)
                .mapToLong(DeviceTime::bootNo)
                .max()
                .orElseThrow();
        DeviceCursor cursor = cursors.lock(source.key(), source.bikeNo(), bootNo);
        if (approval != null) {
            evidences.forEach(evidence -> refineAnchor(source, evidence.response(), approval));
        }
        locks.lock(evidences.stream().flatMap(ReadEvidence::requestIds).collect(Collectors.toSet()));

        TreeMap<Long, ReceivedEvent> events = new TreeMap<>();
        evidences.stream()
                .flatMap(evidence -> evidence.events().stream())
                .forEach(event -> events.putIfAbsent(event.eventSeq(), event));
        RecordedEvents recorded = recorder.record(pass, source, cursor.ackSeq(), new ArrayList<>(events.values()));

        Map<String, EvidenceResult> results = new LinkedHashMap<>();
        for (ReadEvidence evidence : evidences) {
            results.put(evidence.clientRef(), judge(pass, source, evidence, recorded, approval));
        }
        if (!pass.willRunAgain()
                && bikes.lockIfCurrentKey(source.bikeNo(), source.key().bytes())) {
            touchLocated(source, evidences);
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

    private void touchLocated(DeviceSource source, List<ReadEvidence> evidences) {
        evidences.stream()
                .flatMap(ReadEvidence::times)
                .flatMap(time -> cursors.resolve(source.key(), time).stream())
                .map(TimeRange::to)
                .max(Comparator.<OffsetDateTime>naturalOrder())
                // 기준점이 늦게 온 메시지로 잡혀 있으면 계산한 시각이 받은 때보다 늦을 수 있다
                .map(seenAt -> seenAt.isAfter(source.receivedAt()) ? source.receivedAt() : seenAt)
                .ifPresent(seenAt -> lastSeen.touchLocatedIfNewer(source.bikeNo(), seenAt));
    }
}
