package com.moduta.rental.regional.application.rent;

import com.moduta.rental.regional.application.permit.PermitContent;
import com.moduta.rental.regional.application.permit.PermitWriter;
import com.moduta.rental.regional.domain.copy.PolicyCopyRepository;
import com.moduta.rental.regional.domain.copy.PolicyVersion;
import com.moduta.rental.regional.domain.device.DeviceCursorRepository;
import com.moduta.rental.regional.domain.device.DeviceKey;
import com.moduta.rental.regional.domain.permit.HpkeBox;
import com.moduta.rental.regional.domain.permit.PermitPurpose;
import com.moduta.rental.regional.domain.permit.PermitToken.IssuedPermit;
import com.moduta.rental.regional.domain.permit.PermitTokenRepository;
import com.moduta.rental.regional.domain.permit.SessionKeyCipher;
import com.moduta.rental.regional.domain.permit.SignedText;
import com.moduta.rental.regional.domain.rent.RentRequest;
import com.moduta.rental.regional.domain.rent.RentRequestRepository;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 허가값을 만들어 저장한다(F-RNT-01 7단계). 해제 대기 대여 요청을 잠근 트랜잭션에서 부른다. */
@Component
@RequiredArgsConstructor
class PermitIssuer {

    private final RentRequestRepository requests;
    private final PermitTokenRepository tokens;
    private final PolicyCopyRepository policies;
    private final DeviceCursorRepository cursors;
    private final SessionKeyCipher sessionKeys;
    private final PermitWriter writer;

    /**
     * 허가값과 앱에 줄 세션 키.
     *
     * @param sessionKey Base64 44자. 같은 대여 요청이면 다시 승인해도 같다(D-RNT-171)
     */
    record Issued(IssuedPermit permit, String sessionKey) {}

    /**
     * 허가값을 발급한다. 임시 공개키로 암호화할 수 없거나, 이 발급 번호나 뒤 번호로 이미 다른 난수의 허가값을 줬으면 비어 있다.
     *
     * @param signer 단말 응답에 서명한 단말
     */
    Optional<Issued> issue(RentRequest request, UsableResponse response, DeviceKey signer, OffsetDateTime now) {
        String id = request.rentRequestId();
        byte[] encrypted =
                requests.findSessionKey(id).orElseGet(() -> sessionKeys.encrypt(id, sessionKeys.createSessionKey()));
        byte[] sessionKey = sessionKeys.decrypt(id, encrypted);
        byte[] sealed = HpkeBox.sealSessionKey(
                response.ephemeralPublicKey(), request.bikeNo(), id, response.deviceNonce(), sessionKey);
        if (sealed == null) {
            return Optional.empty();
        }
        SignedText value = writer.writePermit(new PermitContent(
                PermitPurpose.RENT,
                request.bikeNo(),
                id,
                id,
                response.deviceNonce(),
                Base64.getEncoder().encodeToString(sealed),
                sessionValidSeconds(request, now),
                cursors.findAckSeq(signer)));
        IssuedPermit permit = new IssuedPermit(response.deviceNonce(), now, value);
        if (tokens.savePermitIfAbsent(id, response.issueNo(), permit) == 0) {
            return Optional.empty();
        }
        requests.savePermitIfPending(id, now, encrypted);
        return Optional.of(new Issued(permit, Base64.getEncoder().encodeToString(sessionKey)));
    }

    /** 같은 단말 난수로 이미 준 허가값. 앱이 답을 받지 못해 같은 요청을 다시 보내면 그대로 돌려준다. */
    Optional<Issued> findIssued(RentRequest request, String deviceNonce) {
        String id = request.rentRequestId();
        return tokens.findAll(id).stream()
                .flatMap(token -> token.findPermit().stream())
                .filter(permit -> permit.isFor(deviceNonce))
                .findFirst()
                .flatMap(permit -> requests.findSessionKey(id)
                        .map(encrypted -> new Issued(
                                permit, Base64.getEncoder().encodeToString(sessionKeys.decrypt(id, encrypted)))));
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
