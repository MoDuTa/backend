package com.moduta.rental.regional.domain.permit;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Objects;
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters;

/** 시험용 단말이 하는 암호화. 허가값의 세션 키를 풀고 미전송 사건을 서버 봉인 공개키로 묶는다(API 명세서 1.3). */
public final class DeviceCrypto {

    /** 시험 설정의 봉인 개인키와 짝인 공개키. 단말 메시지 샘플에 공개된 값이다. */
    private static final byte[] SEAL_PUBLIC_KEY =
            Base64.getDecoder().decode("hSDwCYkwp1R0i33ctD73Wg2/Og0mOBr066SpjqqbTmo=");

    private DeviceCrypto() {}

    /** 단말이 응답마다 새로 만드는 임시 키 */
    public record Ephemeral(byte[] privateKey, String publicKey) {

        public static Ephemeral create() {
            X25519PrivateKeyParameters key = new X25519PrivateKeyParameters(new SecureRandom());
            return new Ephemeral(
                    key.getEncoded(),
                    Base64.getEncoder().encodeToString(key.generatePublicKey().getEncoded()));
        }

        /** 허가값의 {@code sessionKeyEnc}를 풀어 Base64로 돌려준다. */
        public String openSessionKey(String bikeNo, String requestId, String deviceNonce, String encrypted) {
            byte[] opened = HpkeBox.open(
                    privateKey,
                    utf8("MODUTA-SESSION-KEY-V1"),
                    utf8(bikeNo + "\n" + requestId + "\n" + deviceNonce),
                    Base64.getDecoder().decode(encrypted));
            return Base64.getEncoder().encodeToString(Objects.requireNonNull(opened));
        }
    }

    public static byte[] sealRecords(String bikeNo, String json) {
        return Objects.requireNonNull(
                HpkeBox.seal(SEAL_PUBLIC_KEY, utf8("MODUTA-SEALED-RECORDS-V1"), utf8(bikeNo), utf8(json)));
    }

    private static byte[] utf8(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
