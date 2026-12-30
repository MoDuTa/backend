package com.moduta.rental.regional.domain.permit;

import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Base64;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * 발급한 허가 토큰과, 그 토큰의 단말 응답에 준 허가값(ERD 3.3).
 *
 * @param issueNo 같은 요청 안의 발급 번호. 1부터 시작한다
 * @param permit 허가값을 주기 전이면 null
 */
public record PermitToken(
        String requestId,
        int issueNo,
        PermitPurpose purpose,
        String bikeNo,
        String serverKeyId,
        OffsetDateTime tokenIssuedAt,
        @Nullable IssuedPermit permit) {

    /**
     * 발급한 허가값.
     *
     * @param deviceNonce 단말 응답에 적힌 단말 난수(Base64)
     */
    public record IssuedPermit(String deviceNonce, OffsetDateTime issuedAt, SignedText value) {

        /** 이 허가값을 {@code nonce}에 주었는지. Base64를 풀어 바이트로 비교한다. */
        public boolean isFor(String nonce) {
            return Arrays.equals(
                    Base64.getDecoder().decode(deviceNonce), Base64.getDecoder().decode(nonce));
        }
    }

    public Optional<IssuedPermit> findPermit() {
        return Optional.ofNullable(permit);
    }
}
