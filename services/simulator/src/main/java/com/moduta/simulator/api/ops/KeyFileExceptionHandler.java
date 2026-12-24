package com.moduta.simulator.api.ops;

import com.moduta.common.core.error.ErrorCode;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.simulator.api.ops.dto.KeyFileErrorResponse;
import com.moduta.simulator.domain.device.KeyFileRejectedException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** 단말 키 파일의 거절을 행별 오류와 함께 답한다(API-SIM-01). 공통 처리기보다 먼저 본다. */
@Slf4j
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = OpsDeviceKeyController.class)
@RequiredArgsConstructor
public class KeyFileExceptionHandler {

    private final BusinessNumbers numbers;

    @ExceptionHandler
    ResponseEntity<KeyFileErrorResponse> handle(KeyFileRejectedException e) {
        ErrorCode code = e.getErrorCode();
        log.info("업무 거절: {} {}행", code.name(), e.getDetails().size());
        @Nullable String current = LogContext.requestId();
        return ResponseEntity.status(code.getStatus())
                .body(new KeyFileErrorResponse(
                        code.name(),
                        String.valueOf(e.getMessage()),
                        current == null ? numbers.next() : current,
                        e.getDetails()));
    }
}
