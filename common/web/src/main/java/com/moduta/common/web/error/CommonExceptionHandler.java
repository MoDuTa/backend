package com.moduta.common.web.error;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.error.CommonError;
import com.moduta.common.core.error.CommonErrorCodes;
import com.moduta.common.core.error.ErrorCode;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.core.response.ErrorResponse;
import jakarta.validation.ConstraintViolationException;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** 예외를 공통 오류 응답으로 바꾼다(공통 API·DB 규격 6장). 응답에는 서비스 안쪽의 오류 내용을 넣지 않는다. */
@RestControllerAdvice
@Order(Ordered.LOWEST_PRECEDENCE)
public final class CommonExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(CommonExceptionHandler.class);

    private final CommonErrorCodes codes;
    private final BusinessNumbers numbers;

    public CommonExceptionHandler(CommonErrorCodes codes, BusinessNumbers numbers) {
        this.codes = codes;
        this.numbers = numbers;
    }

    @ExceptionHandler
    ResponseEntity<ErrorResponse> handleBusiness(BusinessException e) {
        ErrorCode code = e.getErrorCode();
        log.info("업무 거절: {}", code.name());
        return respond(code, String.valueOf(e.getMessage()));
    }

    @ExceptionHandler
    ResponseEntity<ErrorResponse> handleRemoteCall(RemoteCallException e) {
        log.warn("다른 서비스 호출 실패: {}", e.getMessage(), e.getCause());
        return respond(CommonError.SERVICE_UNAVAILABLE);
    }

    /** 틀린 필드의 이름만 남긴다. 값에는 개인정보가 있을 수 있다. */
    @ExceptionHandler
    ResponseEntity<ErrorResponse> handleInvalidBody(MethodArgumentNotValidException e) {
        List<String> fields =
                e.getFieldErrors().stream().map(FieldError::getField).distinct().toList();
        log.info("입력 검증 실패: {}", fields);
        return respond(CommonError.INVALID_REQUEST);
    }

    @ExceptionHandler({
        HttpMessageNotReadableException.class,
        MethodArgumentTypeMismatchException.class,
        ConstraintViolationException.class
    })
    ResponseEntity<ErrorResponse> handleUnreadable(Exception e) {
        log.info("입력 형식 오류: {}", e.getClass().getSimpleName());
        return respond(CommonError.INVALID_REQUEST);
    }

    /** 요청한 쪽이 연결을 끊어 답할 수 없다. */
    @ExceptionHandler
    void handleDisconnected(AsyncRequestNotUsableException e) {
        log.debug("응답하기 전에 연결이 끊겼습니다", e);
    }

    @ExceptionHandler
    ResponseEntity<ErrorResponse> handleOther(Exception e) {
        // Spring MVC가 스스로 던지는 예외(없는 경로, 빠진 매개변수 등)는 상태 코드를 알고 있다
        HttpStatusCode status = e instanceof org.springframework.web.ErrorResponse known ? known.getStatusCode() : null;
        if (status != null && status.is4xxClientError()) {
            log.info("처리할 수 없는 요청: {}", e.getClass().getSimpleName());
            return respond(notFound(status) ? CommonError.NOT_FOUND : CommonError.INVALID_REQUEST);
        }
        log.error("처리하지 못한 예외", e);
        return respond(CommonError.INTERNAL_ERROR);
    }

    private static boolean notFound(HttpStatusCode status) {
        return status.isSameCodeAs(HttpStatus.NOT_FOUND) || status.isSameCodeAs(HttpStatus.METHOD_NOT_ALLOWED);
    }

    private ResponseEntity<ErrorResponse> respond(CommonError error) {
        ErrorCode code = codes.get(error);
        return respond(code, code.getMessage());
    }

    private ResponseEntity<ErrorResponse> respond(ErrorCode code, String message) {
        return ResponseEntity.status(code.getStatus()).body(ErrorResponse.of(code, message, requestId()));
    }

    private String requestId() {
        @Nullable String current = LogContext.requestId();
        return current == null ? numbers.next() : current;
    }
}
