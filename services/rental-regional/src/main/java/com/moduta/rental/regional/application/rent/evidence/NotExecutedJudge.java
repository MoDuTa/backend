package com.moduta.rental.regional.application.rent.evidence;

import com.moduta.rental.regional.application.rent.RentOutcomes;
import com.moduta.rental.regional.domain.anomaly.Anomaly;
import com.moduta.rental.regional.domain.anomaly.AnomalyRepository;
import com.moduta.rental.regional.domain.anomaly.AnomalyType;
import com.moduta.rental.regional.domain.device.DeviceKey;
import com.moduta.rental.regional.domain.device.NotExecutedProof;
import com.moduta.rental.regional.domain.permit.PermitToken;
import com.moduta.rental.regional.domain.permit.PermitToken.IssuedPermit;
import com.moduta.rental.regional.domain.permit.PermitTokenRepository;
import com.moduta.rental.regional.domain.rent.DecisionBasis;
import com.moduta.rental.regional.domain.rent.FailReason;
import com.moduta.rental.regional.domain.rent.RentRequest;
import com.moduta.rental.regional.domain.rent.RentRequestRepository;
import com.moduta.rental.regional.domain.templock.TempUnlockRequestRepository;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 발급한 허가값이 모두 실행되지 않았다고 증명됐으면 대여 요청이나 임시잠금 해제 요청을 실패로 정한다(R-RNT-05). 대여 요청을 잠근 훑기에서 부른다. */
@Component
@RequiredArgsConstructor
public class NotExecutedJudge {

    /** 이만큼 지나면 단말이 그 허가값을 더는 실행하지 않는다. */
    private static final Duration PERMIT_LIFE = Duration.ofSeconds(10);

    private final RentRequestRepository requests;
    private final PermitTokenRepository tokens;
    private final AnomalyRepository anomalies;
    private final RentOutcomes outcomes;
    private final TempUnlockRequestRepository unlockRequests;

    /**
     * 해제 실행 기록이 없다는 것으로 증명한다(2번·3번).
     *
     * @param signer 응답이나 보고에 서명한 단말. 승인한 단말이 아니면 증명이 아니다(D-RNT-190)
     * @param madeAfter 응답이나 보고를 만든 때의 이른 쪽
     */
    public void judgeAbsence(
            EvidencePass pass, String rentRequestId, DeviceKey signer, OffsetDateTime madeAfter, DecisionBasis basis) {
        requests.findForUpdate(rentRequestId)
                .filter(request -> !pass.isDeferred(rentRequestId) && isProven(request, signer, madeAfter))
                .ifPresent(request -> outcomes.fail(request, basis, FailReason.NOT_EXECUTED, null, pass.now()));
    }

    /** 임시잠금 해제 요청을 같은 방법으로 증명한다. 실패로 정해도 대여와 자전거가 그대로라 승인한 단말과 앞서 받은 증거를 보지 않는다(R-RNT-05). */
    public void judgeUnlockAbsence(EvidencePass pass, String unlockRequestId, OffsetDateTime madeAfter) {
        tokens.findAll(unlockRequestId).stream()
                .flatMap(token -> token.findPermit().stream())
                .map(IssuedPermit::issuedAt)
                .max(Comparator.naturalOrder())
                .filter(lastPermitAt -> madeAfter.isAfter(lastPermitAt.plus(PERMIT_LIFE)))
                .ifPresent(lastPermitAt -> unlockRequests.failIfPending(unlockRequestId, pass.now()));
    }

    private boolean isProven(RentRequest request, DeviceKey signer, OffsetDateTime madeAfter) {
        OffsetDateTime lastPermitAt = request.lastPermitAt();
        return request.isPending()
                && request.deviceKey().equals(signer)
                && lastPermitAt != null
                && madeAfter.isAfter(lastPermitAt.plus(PERMIT_LIFE))
                && !hasEarlierEvidence(request.rentRequestId());
    }

    /**
     * 단말이 서명한 거절로 증명한다(1번). 마지막 허가값의 것이면 앞의 것도 모두 증명된 것으로 본다(D-RNT-217).
     *
     * @return 요청 번호, 단말 난수, 허가값의 서명이 모두 같은 허가값을 발급한 적이 없으면 거짓이다
     */
    public boolean judgeRefusal(EvidencePass pass, NotExecutedProof proof) {
        List<PermitToken> permitted = tokens.findAll(proof.requestId()).stream()
                .filter(token -> token.permit() != null)
                .toList();
        if (permitted.stream().noneMatch(token -> isRefused(token, proof))) {
            return false;
        }
        if (isRefused(permitted.getLast(), proof)) {
            requests.findForUpdate(proof.requestId())
                    .filter(RentRequest::isPending)
                    .ifPresent(request -> outcomes.fail(
                            request, DecisionBasis.NOT_EXECUTED, FailReason.NOT_EXECUTED, null, pass.now()));
            // 임시잠금 해제 요청의 번호는 대여 요청에 없고, 대여 요청의 번호는 임시잠금 해제 요청에 없다
            unlockRequests.failIfPending(proof.requestId(), pass.now());
        }
        return true;
    }

    private static boolean isRefused(PermitToken token, NotExecutedProof proof) {
        return token.findPermit()
                .filter(permit -> permit.isFor(proof.deviceNonce())
                        && permit.value().signature().equals(proof.permitRef()))
                .isPresent();
    }

    /** 센서 오류나 열림 증거를 이미 받았으면, 단말이 하루 지난 기록을 지웠을 수 있어 기록이 없다는 것을 믿지 않는다(D-RNT-192). */
    private boolean hasEarlierEvidence(String rentRequestId) {
        return anomalies.exists(Anomaly.requestKey(AnomalyType.SENSOR_ERROR, rentRequestId))
                || anomalies.exists(Anomaly.requestKey(AnomalyType.OPEN_AFTER_FAIL, rentRequestId));
    }
}
