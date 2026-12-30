package com.moduta.rental.regional.application.permit;

import com.moduta.rental.regional.domain.device.DeviceCursorRepository;
import com.moduta.rental.regional.domain.device.DeviceKey;
import com.moduta.rental.regional.domain.permit.HpkeBox;
import com.moduta.rental.regional.domain.permit.PermitPurpose;
import com.moduta.rental.regional.domain.permit.PermitToken;
import com.moduta.rental.regional.domain.permit.PermitToken.IssuedPermit;
import com.moduta.rental.regional.domain.permit.PermitTokenRepository;
import com.moduta.rental.regional.domain.permit.SessionKeyCipher;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.Optional;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 세션 키를 단말의 임시 공개키로 봉인한 허가값을 만들어 토큰에 저장한다. 그 요청을 잠근 트랜잭션에서 부른다. */
@Component
@RequiredArgsConstructor
public class PermitSealer {

    /** 단말 난수를 받은 뒤 허가값을 전달해야 하는 시간 */
    private static final Duration DELIVERY_LIMIT = Duration.ofSeconds(8);

    private final PermitTokenRepository tokens;
    private final DeviceCursorRepository cursors;
    private final SessionKeyCipher sessionKeys;
    private final PermitWriter writer;

    /**
     * 허가값이 풀 대상.
     *
     * @param requestId 대여 요청 번호나 임시잠금 해제 요청 번호
     */
    public record Target(PermitPurpose purpose, String bikeNo, String rentalId, String requestId) {}

    /**
     * 허가값과 앱에 줄 세션 키.
     *
     * @param sessionKey Base64 44자. 같은 요청이면 다시 승인해도 같다(D-RNT-171)
     */
    public record Issued(IssuedPermit permit, String sessionKey) {

        /** 허가값을 전달해야 하는 기한. 같은 난수로 다시 온 요청이면 단말이 난수를 낸 지 이미 지났으므로 늦출 수 없다. */
        public OffsetDateTime deliverBy(OffsetDateTime receivedAt) {
            OffsetDateTime issuedAt = permit.issuedAt();
            return (receivedAt.isBefore(issuedAt) ? receivedAt : issuedAt).plus(DELIVERY_LIMIT);
        }
    }

    /**
     * 허가값을 만들어 저장한다. 임시 공개키로 암호화할 수 없거나, 이 발급 번호나 뒤 번호로 이미 다른 난수의 허가값을 줬으면 비어 있다.
     *
     * @param signer 단말 응답에 서명한 단말
     * @param sessionKeyEnc 이 요청에 저장한 세션 키. 첫 승인이면 null이고 새로 만든다
     * @param saveSessionKey 허가값을 준 요청에 암호화한 세션 키를 저장하는 방법
     */
    public Optional<Issued> seal(
            Target target,
            UsableResponse response,
            DeviceKey signer,
            byte @Nullable [] sessionKeyEnc,
            long sessionValidSeconds,
            OffsetDateTime now,
            Consumer<byte[]> saveSessionKey) {
        String id = target.requestId();
        byte[] encrypted =
                sessionKeyEnc != null ? sessionKeyEnc : sessionKeys.encrypt(id, sessionKeys.createSessionKey());
        byte[] sessionKey = sessionKeys.decrypt(id, encrypted);
        byte[] sealed = HpkeBox.sealSessionKey(
                response.ephemeralPublicKey(), target.bikeNo(), id, response.deviceNonce(), sessionKey);
        if (sealed == null) {
            return Optional.empty();
        }
        IssuedPermit permit = new IssuedPermit(
                response.deviceNonce(),
                now,
                writer.writePermit(new PermitContent(
                        target.purpose(),
                        target.bikeNo(),
                        target.rentalId(),
                        id,
                        response.deviceNonce(),
                        Base64.getEncoder().encodeToString(sealed),
                        sessionValidSeconds,
                        cursors.findAckSeq(signer))));
        if (tokens.savePermitIfAbsent(id, response.issueNo(), permit) == 0) {
            return Optional.empty();
        }
        saveSessionKey.accept(encrypted);
        return Optional.of(toIssued(id, permit, encrypted));
    }

    /**
     * 같은 단말 난수로 이미 준 허가값. 앱이 답을 받지 못해 같은 요청을 다시 보내면 그대로 돌려준다.
     *
     * @param sessionKeyEnc 이 요청에 저장한 세션 키. 없으면 준 허가값도 없다
     */
    public Optional<Issued> findIssued(String requestId, String deviceNonce, byte @Nullable [] sessionKeyEnc) {
        if (sessionKeyEnc == null) {
            return Optional.empty();
        }
        return tokens.findAll(requestId).stream()
                .map(PermitToken::findPermit)
                .flatMap(Optional::stream)
                .filter(permit -> permit.isFor(deviceNonce))
                .findFirst()
                .map(permit -> toIssued(requestId, permit, sessionKeyEnc));
    }

    private Issued toIssued(String requestId, IssuedPermit permit, byte[] sessionKeyEnc) {
        return new Issued(permit, Base64.getEncoder().encodeToString(sessionKeys.decrypt(requestId, sessionKeyEnc)));
    }
}
