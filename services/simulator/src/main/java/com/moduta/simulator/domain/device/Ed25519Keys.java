package com.moduta.simulator.domain.device;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.interfaces.EdECPrivateKey;
import java.security.spec.NamedParameterSpec;
import java.util.Arrays;

/** 단말 키(Ed25519)의 짝을 확인한다. */
final class Ed25519Keys {

    private Ed25519Keys() {}

    /**
     * 개인키에서 공개키를 계산한다.
     *
     * <p>JDK에는 개인키로 공개키를 구하는 공개 API가 없다. 키를 만들 때 난수로 쓰는 32바이트가 곧 개인키(RFC 8032 5.1.5)라 그 자리에 개인키를 넣는다. 서명하고
     * 검증해 보는 방법은 네 배 느려, 11만 행 파일이 Gateway의 응답 대기 60초를 넘는다.
     */
    static byte[] publicKeyOf(byte[] privateKey) {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("Ed25519");
            generator.initialize(NamedParameterSpec.ED25519, new FixedRandom(privateKey));
            KeyPair pair = generator.generateKeyPair();
            byte[] used = ((EdECPrivateKey) pair.getPrivate()).getBytes().orElseThrow();
            if (!Arrays.equals(used, privateKey)) {
                throw new IllegalStateException("JDK가 넣은 개인키로 키를 만들지 않았습니다");
            }
            // X.509 형식의 마지막 32바이트가 공개키다(RFC 8410)
            byte[] encoded = pair.getPublic().getEncoded();
            return Arrays.copyOfRange(encoded, encoded.length - privateKey.length, encoded.length);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 정해진 값만 내는 난수. 새 키를 만드는 데 쓰지 않는다. */
    private static final class FixedRandom extends SecureRandom {

        private static final long serialVersionUID = 1L;

        private final byte[] value;

        FixedRandom(byte[] value) {
            this.value = value.clone();
        }

        @Override
        public void nextBytes(byte[] bytes) {
            if (bytes.length != value.length) {
                throw new IllegalStateException("JDK가 요청한 길이가 다릅니다");
            }
            System.arraycopy(value, 0, bytes, 0, bytes.length);
        }
    }
}
