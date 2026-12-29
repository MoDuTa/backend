package com.moduta.rental.regional.domain.anomaly;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * 관리자가 볼 이상 건.
 *
 * @param stationId 관련 대여소
 * @param relatedId 관련 번호(대여 번호 등)
 * @param dedupeKey 한 번만 남겨야 하는 이상 건의 키
 * @param evidence 근거. 종류마다 항목이 다르다
 */
public record Anomaly(
        AnomalyType type,
        String bikeNo,
        @Nullable String stationId,
        @Nullable String relatedId,
        String dedupeKey,
        Map<String, Object> evidence,
        OffsetDateTime occurredAt) {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    /** 자전거·종류마다 하루(한국 시각)에 한 건만 남는 이상 건(D-RNT-187) */
    public static Anomaly daily(
            AnomalyType type,
            String bikeNo,
            @Nullable String relatedId,
            Map<String, Object> evidence,
            OffsetDateTime occurredAt) {
        String dedupeKey = "%s:%s:%s"
                .formatted(type, bikeNo, occurredAt.atZoneSameInstant(KOREA).toLocalDate());
        return new Anomaly(type, bikeNo, null, relatedId, dedupeKey, evidence, occurredAt);
    }
}
