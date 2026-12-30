package com.moduta.rental.regional.domain.permit;

import java.util.List;
import org.jspecify.annotations.Nullable;

/** 그 지자체의 서버 봉인 키(D-RNT-172). 묶음에 키 ID가 없으므로 교체 중에는 새 개인키, 옛 개인키 순서로 연다. */
public final class SealedRecordOpener {

    private final List<byte[]> privateKeys;

    /**
     * 배포 비밀값으로 만든다.
     *
     * @throws IllegalStateException 키가 하나도 없거나 형식이 틀릴 때. 서비스가 뜨지 않게 한다
     */
    public SealedRecordOpener(List<String> encodedPrivateKeys) {
        if (encodedPrivateKeys.isEmpty()) {
            throw new IllegalStateException("서버 봉인 개인키가 없습니다");
        }
        this.privateKeys = encodedPrivateKeys.stream()
                .map(key -> SecretKeys.decode("서버 봉인 개인키", key))
                .toList();
    }

    /** 묶음을 연다. 어느 개인키로도 열리지 않으면 null이다. */
    public byte @Nullable [] open(String bikeNo, byte[] sealed) {
        for (byte[] privateKey : privateKeys) {
            byte[] opened = HpkeBox.openRecords(privateKey, bikeNo, sealed);
            if (opened != null) {
                return opened;
            }
        }
        return null;
    }
}
