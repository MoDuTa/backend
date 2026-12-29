package com.moduta.payment.domain;

import java.time.OffsetDateTime;

/**
 * 목록에서 한 쪽이 끝난 자리. 시각이 같은 거래가 있어 번호까지 비교한다.
 *
 * @param at 마지막 줄의 정렬 시각
 * @param id 마지막 줄의 번호
 */
public record PagePosition(OffsetDateTime at, String id) {}
