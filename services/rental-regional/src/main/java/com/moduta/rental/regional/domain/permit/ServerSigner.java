package com.moduta.rental.regional.domain.permit;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.EdECPrivateKeySpec;
import java.security.spec.NamedParameterSpec;
import java.util.Base64;
import java.util.regex.Pattern;

/** 그 지자체의 서버 서명 키(D-RNT-172·174). 허가 토큰과 허가값에 Ed25519로 서명한다. 오류 문구에 키를 넣지 않는다. */
public final class ServerSigner {

    private static final String ALGORITHM = "Ed25519";
    private static final Pattern KEY_ID = Pattern.compile("rnt-([0-9]{3})-sign-[0-9]{6}-v[0-9]{1,4}");

    private final String keyId;
    private final PrivateKey privateKey;

    /**
     * 배포 비밀값으로 만든다.
     *
     * @throws IllegalStateException 키가 없거나 형식이 틀리거나 다른 지자체의 키 ID일 때. 서비스가 뜨지 않게 한다
     */
    public ServerSigner(String tenantId, String keyId, String encodedPrivateKey) {
        var matcher = KEY_ID.matcher(keyId);
        if (!matcher.matches() || !matcher.group(1).equals(tenantId)) {
            throw new IllegalStateException("서버 서명 키 ID가 이 지자체의 형식이 아닙니다: " + keyId);
        }
        this.keyId = keyId;
        byte[] seed = SecretKeys.decode("서버 서명 개인키", encodedPrivateKey);
        try {
            this.privateKey = KeyFactory.getInstance(ALGORITHM)
                    .generatePrivate(new EdECPrivateKeySpec(NamedParameterSpec.ED25519, seed));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("서버 서명 개인키를 읽지 못했습니다");
        }
    }

    public String keyId() {
        return keyId;
    }

    public SignedText sign(byte[] payload) {
        try {
            Signature signer = Signature.getInstance(ALGORITHM);
            signer.initSign(privateKey);
            signer.update(payload);
            Base64.Encoder encoder = Base64.getEncoder();
            return new SignedText(encoder.encodeToString(payload), encoder.encodeToString(signer.sign()));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("서버 서명을 만들지 못했습니다", e);
        }
    }
}
