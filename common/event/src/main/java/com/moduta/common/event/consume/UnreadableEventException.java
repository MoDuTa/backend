package com.moduta.common.event.consume;

import tools.jackson.core.JacksonException;

/** 형식이 틀렸거나 모르는 이벤트. 다시 해도 같으므로 재시도 없이 실패 토픽으로 간다. */
public class UnreadableEventException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public UnreadableEventException(String message) {
        super(message);
    }

    /** 읽지 못한 자리만 남긴다. Jackson의 예외 문구에는 받은 값이 들어 있어 원인으로도 붙이지 않는다(디렉터리 설계 7.9). */
    static UnreadableEventException at(String message, JacksonException e) {
        return new UnreadableEventException(message + ": " + e.getClass().getSimpleName() + " " + e.getPathReference());
    }
}
