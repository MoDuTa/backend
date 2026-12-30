package com.moduta.payment.domain;

import java.time.OffsetDateTime;

/**
 * 목록에서 한 쪽이 끝난 자리. 시각이 같은 거래가 있어 번호까지 비교한다.
 *
 * @param at 마지막 줄의 정렬 시각
 * @param id 마지막 줄의 번호
 */
public record PagePosition(OffsetDateTime at, String id) {

    /** 커서는 서명하지 않아 값이 빠진 채로 올 수 있다. 여기서 막으면 커서를 푸는 쪽이 잘못된 커서로 거절한다. */
    public PagePosition {
        if (at == null || id == null || id.isBlank()) {
            throw new IllegalArgumentException("목록에서 이어 받을 자리에 시각이나 번호가 없습니다");
        }
    }
}
