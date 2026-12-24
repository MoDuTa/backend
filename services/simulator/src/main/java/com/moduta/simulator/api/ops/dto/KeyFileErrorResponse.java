package com.moduta.simulator.api.ops.dto;

import com.moduta.simulator.domain.device.KeyFileError;
import java.util.List;

/**
 * API-SIM-01의 오류 응답. 공통 오류 응답에 행별 오류를 더한다.
 *
 * @param details 틀린 행과 이유
 */
public record KeyFileErrorResponse(String code, String message, String requestId, List<KeyFileError> details) {}
