package com.moduta.common.core.error;

import lombok.Getter;

/** 업무 거절. 던지면 트랜잭션이 되돌려지고 오류 코드가 공통 응답으로 나간다. */
@Getter
public class BusinessException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final transient ErrorCode errorCode;

    public BusinessException(ErrorCode errorCode) {
        this(errorCode, errorCode.getMessage());
    }

    /** 안내에 요청마다 다른 값(만료 시각 등)이 들어갈 때만 쓴다. 이 문장이 응답에 그대로 나간다. */
    public BusinessException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }
}
