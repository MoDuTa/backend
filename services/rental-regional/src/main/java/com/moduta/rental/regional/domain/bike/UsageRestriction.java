package com.moduta.rental.regional.domain.bike;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * bike에 요청하는 사용 제한 지정.
 *
 * @param basisId 미회수 전환일 때만 있는 근거 번호
 * @param occurredAt 신고·발견 시각
 */
public record UsageRestriction(
        String bikeNo, String reasonType, @Nullable String basisId, long setSeq, OffsetDateTime occurredAt) {}
