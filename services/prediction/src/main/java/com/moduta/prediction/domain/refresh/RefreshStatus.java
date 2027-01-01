package com.moduta.prediction.domain.refresh;

/** API마다 두는 지자체 예측 상태(0.3). 첫 성공 전에는 없다. */
public enum RefreshStatus {
    FRESH,
    DELAYED,
    STOPPED
}
