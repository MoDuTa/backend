package com.moduta.rental.regional.application.rent.evidence;

import com.moduta.rental.regional.application.bike.BikeLocks;
import com.moduta.rental.regional.application.port.RentEventPort.ReleaseReason;
import com.moduta.rental.regional.application.rent.RentOutcomes;
import com.moduta.rental.regional.domain.anomaly.Anomaly;
import com.moduta.rental.regional.domain.anomaly.AnomalyRepository;
import com.moduta.rental.regional.domain.anomaly.AnomalyType;
import com.moduta.rental.regional.domain.bike.BikeUsage;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.permit.PermitTokenRepository;
import com.moduta.rental.regional.domain.rent.DecisionBasis;
import com.moduta.rental.regional.domain.rent.RentRequest;
import com.moduta.rental.regional.domain.rent.RentRequestRepository;
import com.moduta.rental.regional.domain.rent.RentRequestStatus;
import com.moduta.rental.regional.domain.rent.SlotAnswer;
import com.moduta.rental.regional.domain.rent.SlotRejection;
import com.moduta.rental.regional.domain.rental.StartedRental;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * 열림 증거로 대여를 확정할지 정한다(R-RNT-04, ERD 3.11의 표).
 *
 * <p>단말의 행을 잠그고, 다룰 대여 요청을 모두 잠근 훑기에서 부른다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OpenEvidenceJudge {

    /** 자리를 기다리는 사이 대여 요청이 바뀌면 처음부터 한 번만 다시 본다(F-RNT-16 E10). */
    private static final int MAX_ATTEMPTS = 2;

    private final RentRequestRepository requests;
    private final PermitTokenRepository tokens;
    private final AnomalyRepository anomalies;
    private final BikeLocks bikes;
    private final RentOutcomes outcomes;

    /** 열림 증거 하나의 판정 */
    public enum Verdict {
        /** 이 증거로 대여를 확정함 */
        CONFIRMED,
        /** 이미 확정됐거나 이상 건만 남김. 사건은 기록만 한다 */
        RECORDED,
        /** 확정을 미룸. 사건을 저장하지 않아 다시 오게 한다 */
        DEFERRED
    }

    /**
     * 열림 증거를 판정한다.
     *
     * @param deviceNonce 그 해제에 쓴 단말 난수. 모르면 null이고 시작 시각을 마지막 허가값의 발급 시각으로 한다(D-RNT-216)
     * @param evidence 이상 건에 남길 근거
     */
    public Verdict judge(
            EvidencePass pass, String rentRequestId, @Nullable String deviceNonce, Map<String, Object> evidence) {
        if (pass.isDeferred(rentRequestId)) {
            return Verdict.DEFERRED;
        }
        RentRequest request = requests.findForUpdate(rentRequestId).orElseThrow();
        OffsetDateTime lastPermitAt = request.lastPermitAt();
        if (request.status() == RentRequestStatus.CONFIRMED) {
            return Verdict.RECORDED;
        }
        if (lastPermitAt == null) {
            // 단말은 허가값 없이 열지 않는다. 확정하려면 시작 시각이 있어야 하므로 기록만 한다
            log.warn("허가값을 발급하지 않은 대여 요청의 열림 증거를 받았습니다: {}", rentRequestId);
            return Verdict.RECORDED;
        }
        String userId = request.userId();
        OffsetDateTime startedAt =
                tokens.findPermitIssuedAt(rentRequestId, deviceNonce).orElse(lastPermitAt);
        if (request.isPending() && !request.isReleasedByReport() && userId != null) {
            confirm(pass, request, userId, startedAt);
            return Verdict.CONFIRMED;
        }
        if (anomalies.exists(Anomaly.requestKey(AnomalyType.OPEN_AFTER_FAIL, rentRequestId))) {
            return Verdict.RECORDED;
        }
        if (userId == null || !isBikeUntouched(request)) {
            leaveOnly(pass, request, evidence);
            return Verdict.RECORDED;
        }
        return judgeWithSlot(pass, request, userId, startedAt, evidence);
    }

    /** 센서 오류를 요청마다 한 건 남긴다. 대여 요청은 그대로 둔다(D-RNT-193). */
    public void leaveSensorError(EvidencePass pass, String rentRequestId, String bikeNo, Map<String, Object> evidence) {
        anomalies.insertIfAbsent(
                Anomaly.perRequest(AnomalyType.SENSOR_ERROR, bikeNo, rentRequestId, evidence, pass.now()));
    }

    /** 대여로 확정했는지. 열림 증거를 판정했는데도 아니면 이상 건만 남긴 것이라, 그 잠금 결과도 기록만 한다(D-RNT-199). */
    public boolean isConfirmed(String rentRequestId) {
        return requests.find(rentRequestId).orElseThrow().status() == RentRequestStatus.CONFIRMED;
    }

    private Verdict judgeWithSlot(
            EvidencePass pass,
            RentRequest request,
            String userId,
            OffsetDateTime startedAt,
            Map<String, Object> evidence) {
        String id = request.rentRequestId();
        SlotReply reply = pass.reply(id);
        if (reply != null && isUnchanged(request, reply.ask())) {
            return settle(pass, request, userId, startedAt, reply.answer(), evidence);
        }
        int attempt = reply == null ? 1 : reply.ask().attempt() + 1;
        if (attempt > MAX_ATTEMPTS) {
            // 나중에 바꾼 쪽이 더 뒤 차수로 자리를 마무리하므로 해제를 보내지 않는다
            pass.giveUp(id);
            return Verdict.DEFERRED;
        }
        pass.ask(new SlotAsk(userId, id, request.status(), requests.raiseSlotSeq(id), attempt));
        return Verdict.DEFERRED;
    }

    private Verdict settle(
            EvidencePass pass,
            RentRequest request,
            String userId,
            OffsetDateTime startedAt,
            @Nullable SlotAnswer answer,
            Map<String, Object> evidence) {
        if (answer == null || answer.rejection() == SlotRejection.ALREADY_RELEASED) {
            // 중앙이 자리를 잡고 응답만 유실됐을 수 있어 해제를 바로 보낸다
            outcomes.releaseSlot(request, releaseReason(request), pass.now());
            pass.giveUp(request.rentRequestId());
            return Verdict.DEFERRED;
        }
        if (!answer.isTaken()) {
            leaveOnly(pass, request, evidence);
            return Verdict.RECORDED;
        }
        confirm(pass, request, userId, startedAt);
        leaveAnomaly(pass, request, evidence);
        return Verdict.CONFIRMED;
    }

    private void confirm(EvidencePass pass, RentRequest request, String userId, OffsetDateTime startedAt) {
        boolean isLate = !request.isPending() || request.isReleasedByReport();
        DecisionBasis basis = isLate ? DecisionBasis.LATE_EVIDENCE : DecisionBasis.UNLOCK_EVIDENCE;
        StartedRental rental = outcomes.confirm(request, userId, startedAt, basis, null, pass.now());
        if (isLate || request.escalatedAt() != null) {
            pass.addLateConfirmed(rental, userId);
        }
    }

    private void leaveOnly(EvidencePass pass, RentRequest request, Map<String, Object> evidence) {
        leaveAnomaly(pass, request, evidence);
        outcomes.releaseSlot(request, releaseReason(request), pass.now());
    }

    private void leaveAnomaly(EvidencePass pass, RentRequest request, Map<String, Object> evidence) {
        anomalies.insertIfAbsent(Anomaly.perRequest(
                AnomalyType.OPEN_AFTER_FAIL, request.bikeNo(), request.rentRequestId(), evidence, pass.now()));
    }

    /** 실패로 정하면서 대기로 되돌린 뒤 이용 상태도 현재 대여소도 바뀌지 않았는지(D-RNT-152). 해제 대기면 자전거를 잡고 있다. */
    private boolean isBikeUntouched(RentRequest request) {
        if (request.isPending()) {
            return true;
        }
        BikeUsage usage = bikes.lock(request.bikeNo()).orElseThrow().usage();
        return usage.status() == UsageStatus.IDLE
                && usage.stateChangedAt().isEqual(Objects.requireNonNull(request.decidedAt()));
    }

    private static boolean isUnchanged(RentRequest request, SlotAsk ask) {
        return request.status() == ask.status() && request.slotSeq() == ask.slotSeq();
    }

    private static ReleaseReason releaseReason(RentRequest request) {
        return request.isPending() ? ReleaseReason.REPORT_RELEASED : ReleaseReason.REQUEST_FAILED;
    }
}
