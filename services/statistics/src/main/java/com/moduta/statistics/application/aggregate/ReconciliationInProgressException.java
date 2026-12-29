package com.moduta.statistics.application.aggregate;

/** F-STT-03 E3, D-STT-16 일일 대조 재구성 중(`REBUILDING`)인 날짜의 이벤트를 공통 재시도로 되돌리는 예외. */
public class ReconciliationInProgressException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ReconciliationInProgressException(String message) {
        super(message);
    }
}
