package com.moduta.simulator.application.device;

import java.util.List;

/**
 * F-SIM-11 자산 사본 반영(E3). 식별번호를 뗄 단말이 이미 도착했는데 예약한 잠금을 아직 하지 못했다. 떼면 예약과 세션이 지워져 잠금 결과를 만들 수 없으므로 변경을 되돌리고 다시
 * 한다.
 */
class ArrivedLockPendingException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    ArrivedLockPendingException(List<String> deviceIds) {
        super("도착한 가상 단말의 예약한 잠금이 남아 있어 식별번호를 떼지 않습니다. deviceId=" + deviceIds);
    }
}
