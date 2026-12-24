package com.moduta.simulator.domain.device;

import com.moduta.common.core.error.BusinessException;
import com.moduta.simulator.domain.SimulatorErrorCode;
import java.util.List;
import lombok.Getter;

/** 단말 키 파일의 거절(F-SIM-01 E1·E2). 행별 오류를 함께 답해야 해서 공통 예외와 나눈다. */
@Getter
public class KeyFileRejectedException extends BusinessException {

    private static final long serialVersionUID = 1L;

    private final transient List<KeyFileError> details;

    public KeyFileRejectedException(SimulatorErrorCode code, List<KeyFileError> details) {
        super(code);
        this.details = List.copyOf(details);
    }
}
