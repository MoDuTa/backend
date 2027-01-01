package com.moduta.billing.application.opscase.dto;

import java.util.Objects;

/** 담당 계정 목록을 이어 읽을 자리. 계정 번호 순서다. */
public record OperatorCursor(String accountId) {

    /** 서버가 준 커서면 비어 있지 않다. */
    public OperatorCursor {
        Objects.requireNonNull(accountId);
    }
}
