package com.moduta.rental.regional.application.device;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.error.ErrorCode;

/**
 * 단말 메시지를 통째로 버릴 때 던진다(F-RNT-16 E1, E2).
 *
 * <p>다른 업무 거절과 달리 트랜잭션을 되돌리지 않는다. 되돌리면 버린 이유로 남긴 이상 건도 사라진다.
 */
class DeviceMessageRejectedException extends BusinessException {

    private static final long serialVersionUID = 1L;

    DeviceMessageRejectedException(ErrorCode errorCode) {
        super(errorCode);
    }
}
