package com.moduta.simulator.domain.device;

import java.util.List;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

/** 남길 잠금 결과(ERD 3.7·3.8). */
@Getter
@RequiredArgsConstructor
public final class NewLockResult {

    /** 서명한 잠금 결과 사건. 대여 번호와 잠근 시각이 들어 있다. */
    private final DeviceEvent event;
    /** 레버 덜 잠김 재현이면 false */
    private final boolean isFullyLocked;

    private final BeaconSighting beacons;
    private final List<GpsPoint> gps;
    /** 잠글 때 세션에 있던 세션 키. 이 결과를 받아 갈 때만 쓴다(D-SIM-12). */
    private final byte @Nullable [] verifyKeyEnc;
}
