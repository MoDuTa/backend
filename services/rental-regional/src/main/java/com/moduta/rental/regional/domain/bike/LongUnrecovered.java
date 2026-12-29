package com.moduta.rental.regional.domain.bike;

import java.time.OffsetDateTime;

/**
 * 장기 미회수 표시(D-RNT-99).
 *
 * @param changeSeq 변경 차수. 받는 쪽은 더 큰 차수만 반영한다
 * @param changedAt 바뀐 시각. 회수 실패로 Y가 되면 회수 실패 신고 시각이다
 */
public record LongUnrecovered(String bikeNo, boolean isLongUnrecovered, long changeSeq, OffsetDateTime changedAt) {}
