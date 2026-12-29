package com.moduta.billing.domain;

/** 받은 이벤트가 저장한 것과 어긋나거나 아직 다루지 못하는 내용이라 반영하지 않는다. 다시 해도 같으므로 받는 쪽이 바로 실패 토픽에 남긴다. */
public class UnprocessableEventException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * 반영하지 않는 까닭을 남긴다.
     *
     * @param message 회원 번호와 금액은 넣지 않는다
     */
    public UnprocessableEventException(String message) {
        super(message);
    }
}
