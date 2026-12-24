package com.moduta.simulator.domain.device;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 단말 키 파일에서 확인을 마친 한 행. */
@Getter
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public final class DeviceKeyRow {

    /** 파일의 줄 번호. 열 이름이 1이라 첫 키는 2다. */
    private final int row;

    private final byte[] publicKey;
    private final byte[] privateKey;
    private final String fingerprint;
}
