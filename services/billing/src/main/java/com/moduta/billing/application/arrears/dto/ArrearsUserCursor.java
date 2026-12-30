package com.moduta.billing.application.arrears.dto;

import java.util.Objects;

/** 지자체 이용자별 미납을 이어 읽을 자리. 회원 번호 순서다. */
public record ArrearsUserCursor(String userId) {

    /** 서버가 준 커서면 비어 있지 않다. */
    public ArrearsUserCursor {
        Objects.requireNonNull(userId);
    }
}
