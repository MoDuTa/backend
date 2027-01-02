package com.moduta.rental.regional.application.rent;

import com.moduta.rental.regional.application.permit.PermitSealer;
import com.moduta.rental.regional.application.permit.PermitSealer.Issued;
import com.moduta.rental.regional.application.permit.PermitSealer.Target;
import com.moduta.rental.regional.application.permit.UsableResponse;
import com.moduta.rental.regional.domain.copy.PolicyCopyRepository;
import com.moduta.rental.regional.domain.copy.PolicyVersion;
import com.moduta.rental.regional.domain.device.DeviceKey;
import com.moduta.rental.regional.domain.permit.PermitPurpose;
import com.moduta.rental.regional.domain.rent.RentRequest;
import com.moduta.rental.regional.domain.rent.RentRequestRepository;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 대여의 허가값을 만들어 저장한다(F-RNT-01 7단계). 해제 대기 대여 요청을 잠근 트랜잭션에서 부른다. */
@Component
@RequiredArgsConstructor
class PermitIssuer {

    private final RentRequestRepository requests;
    private final PolicyCopyRepository policies;
    private final PermitSealer sealer;

    /**
     * 허가값을 발급한다. 임시 공개키로 암호화할 수 없거나, 이 발급 번호나 뒤 번호로 이미 다른 난수의 허가값을 줬으면 비어 있다.
     *
     * @param signer 단말 응답에 서명한 단말
     */
    Optional<Issued> issue(RentRequest request, UsableResponse response, DeviceKey signer, OffsetDateTime now) {
        String id = request.rentRequestId();
        return sealer.seal(
                new Target(PermitPurpose.RENT, request.bikeNo(), id, id),
                response,
                signer,
                requests.findSessionKey(id).orElse(null),
                sessionValidSeconds(request, now),
                now,
                sessionKey -> requests.savePermitIfPending(id, now, sessionKey));
    }

    /** 같은 단말 난수로 이미 준 허가값. 앱이 답을 받지 못해 같은 요청을 다시 보내면 그대로 돌려준다. */
    Optional<Issued> findIssued(RentRequest request, String deviceNonce) {
        String id = request.rentRequestId();
        return sealer.findIssued(id, deviceNonce, requests.findSessionKey(id).orElse(null));
    }

    /**
     * 1회 이용 시간에 지자체 도난 기준을 더한 시간. 그 뒤에는 도난으로 끝난 대여라 세션 키로 열 수 없어야 한다.
     *
     * <p>선점한 뒤 취소된 예약으로 밝혀져 사본에서 지운 버전이면(D-RNT-180) 지금 정책의 기준을 쓴다. 그것도 없으면 이용 시간만 준다. 그 뒤의 임시잠금은 예비
     * 경로로 풀 수 있어 대여를 막는 것보다 낫다.
     */
    private long sessionValidSeconds(RentRequest request, OffsetDateTime now) {
        int theftHours = policies.find(request.policyVersion())
                .or(() -> policies.findCurrent(now))
                .map(PolicyVersion::theftHours)
                .orElse(0);
        return Duration.ofMinutes(request.rideMinutes()).plusHours(theftHours).toSeconds();
    }
}
