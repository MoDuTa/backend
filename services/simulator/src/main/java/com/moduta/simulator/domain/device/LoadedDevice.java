package com.moduta.simulator.domain.device;

import com.moduta.simulator.domain.device.DeviceSecretCipher.SecretType;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 적재할 가상 단말. 개인키는 암호화한 값만 가진다(R-SIM-02). */
@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class LoadedDevice {

    private final String deviceId;
    private final byte[] publicKey;
    private final String keyFingerprint;
    private final byte[] privateKeyEnc;
    private final String encKeyId;

    public static LoadedDevice create(String deviceId, DeviceKeyRow key, DeviceSecretCipher cipher) {
        String keyId = cipher.currentKeyId();
        return new LoadedDevice(
                deviceId,
                key.getPublicKey(),
                key.getFingerprint(),
                cipher.encrypt(keyId, SecretType.DEVICE_PRIVATE_KEY, deviceId, key.getPrivateKey()),
                keyId);
    }
}
