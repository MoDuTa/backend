package com.moduta.simulator.application.device;

import com.moduta.simulator.domain.device.DeviceSecretCipher;
import com.moduta.simulator.domain.device.DeviceSecretCipher.SecretType;
import com.moduta.simulator.domain.device.Ed25519Keys;
import com.moduta.simulator.domain.device.SignedValue;
import com.moduta.simulator.domain.device.VirtualDevice;
import java.security.SecureRandom;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 가상 단말의 서명. 개인키는 서명하는 동안만 푼다(R-SIM-02). */
@Component
@RequiredArgsConstructor
class DeviceSigner {

    private static final int PRIVATE_KEY_BYTES = 32;

    private final DeviceSecretCipher cipher;
    private final SecureRandom random = new SecureRandom();

    /** 단말의 원래 키로 서명한다. */
    SignedValue sign(VirtualDevice device, byte[] payload) {
        byte[] privateKey = cipher.decrypt(
                device.getEncKeyId(), SecretType.DEVICE_PRIVATE_KEY, device.getDeviceId(), device.getPrivateKeyEnc());
        return Ed25519Keys.sign(privateKey, payload);
    }

    /** 단말 응답과 사건에 서명한다. 서명 불일치 재현이나 가짜 후보면 한 번 쓰고 버리는 다른 키로 한다(R-SIM-06). */
    SignedValue sign(LockedCandidate candidate, byte[] payload) {
        if (!candidate.signsWithOtherKey()) {
            return sign(candidate.device(), payload);
        }
        byte[] otherKey = new byte[PRIVATE_KEY_BYTES];
        random.nextBytes(otherKey);
        return Ed25519Keys.sign(otherKey, payload);
    }
}
