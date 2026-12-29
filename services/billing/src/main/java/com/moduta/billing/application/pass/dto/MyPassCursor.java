package com.moduta.billing.application.pass.dto;

import java.time.Instant;
import java.util.Objects;

/**
 * 내 이용권 목록의 다음 쪽을 이을 자리.
 *
 * @param listedAt 첫 쪽을 조회한 시각. 쪽을 넘기는 사이 만료된 이용권이 두 번 나오지 않게 화면 상태를 이 시각으로 정한다
 * @param position 앞 쪽 마지막 줄의 자리
 */
public record MyPassCursor(Instant listedAt, MyPassPosition position) {

    /** 서버가 준 커서가 아니면 만들지 못하게 한다. */
    public MyPassCursor {
        Objects.requireNonNull(listedAt);
        Objects.requireNonNull(position);
    }
}
