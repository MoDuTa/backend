package com.moduta.simulator.domain.device;

import java.security.GeneralSecurityException;
import java.security.InvalidKeyException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.SignatureException;
import java.security.interfaces.EdECPrivateKey;
import java.security.spec.EdECPrivateKeySpec;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.NamedParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.HexFormat;

/** 단말 키(Ed25519)의 짝 확인, 단말의 서명, 서버 서명 확인. 서명은 JSON을 다시 만들지 않고 바이트 그대로 다룬다. */
public final class Ed25519Keys {

    private static final String ALGORITHM = "Ed25519";
    /** 32바이트 공개키 앞에 붙이면 X.509 형식이 된다(RFC 8410). */
    private static final byte[] X509_PREFIX = HexFormat.of().parseHex("302a300506032b6570032100");

    private Ed25519Keys() {}

    public static SignedValue sign(byte[] privateKey, byte[] payload) {
        try {
            Signature signer = Signature.getInstance(ALGORITHM);
            signer.initSign(KeyFactory.getInstance(ALGORITHM)
                    .generatePrivate(new EdECPrivateKeySpec(NamedParameterSpec.ED25519, privateKey)));
            signer.update(payload);
            return new SignedValue(payload, signer.sign());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("단말 서명을 만들지 못했습니다", e);
        }
    }

    /** 이 공개키로 서명한 값인지. 키나 서명의 형식이 틀려도 아닌 것으로 본다. */
    public static boolean hasSigned(byte[] publicKey, SignedValue value) {
        try {
            byte[] encoded = Arrays.copyOf(X509_PREFIX, X509_PREFIX.length + publicKey.length);
            System.arraycopy(publicKey, 0, encoded, X509_PREFIX.length, publicKey.length);
            Signature verifier = Signature.getInstance(ALGORITHM);
            verifier.initVerify(KeyFactory.getInstance(ALGORITHM).generatePublic(new X509EncodedKeySpec(encoded)));
            verifier.update(value.getPayload());
            return verifier.verify(value.getSignature());
        } catch (InvalidKeySpecException | InvalidKeyException | SignatureException e) {
            return false;
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 개인키에서 공개키를 계산한다.
     *
     * <p>JDK에는 개인키로 공개키를 구하는 공개 API가 없다. 키를 만들 때 난수로 쓰는 32바이트가 곧 개인키(RFC 8032 5.1.5)라 그 자리에 개인키를 넣는다. 서명하고
     * 검증해 보는 방법은 네 배 느려, 11만 행 파일이 Gateway의 응답 대기 60초를 넘는다.
     */
    static byte[] publicKeyOf(byte[] privateKey) {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance(ALGORITHM);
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
