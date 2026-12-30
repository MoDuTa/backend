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
 * @param dedupeKey 한 번만 남겨야 하는 이상 건의 키. 사건처럼 한 번만 처리하는 것에서 남기면 null
 * @param evidence 근거. 종류마다 항목이 다르다
 */
public record Anomaly(
        AnomalyType type,
        String bikeNo,
        @Nullable String stationId,
        @Nullable String relatedId,
        @Nullable String dedupeKey,
        Map<String, Object> evidence,
        OffsetDateTime occurredAt) {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    /** 한 번만 처리하는 단말 사건이나 대여 종료에서 남기는 이상 건. 중복을 따로 막지 않는다(ERD 3.22) */
    public static Anomaly once(
            AnomalyType type,
            String bikeNo,
            @Nullable String stationId,
            String rentalId,
            Map<String, Object> evidence,
            OffsetDateTime occurredAt) {
        return new Anomaly(type, bikeNo, stationId, rentalId, null, evidence, occurredAt);
    }

    /** 대여 요청·종류마다 한 건만 남는 이상 건. 관리자가 닫은 뒤에도 다시 남지 않는다(D-RNT-193·199) */
    public static Anomaly perRequest(
            AnomalyType type,
            String bikeNo,
            String rentRequestId,
            Map<String, Object> evidence,
            OffsetDateTime occurredAt) {
        return new Anomaly(type, bikeNo, null, rentRequestId, requestKey(type, rentRequestId), evidence, occurredAt);
    }

    /** {@link #perRequest}로 남긴 이상 건의 키 */
    public static String requestKey(AnomalyType type, String rentRequestId) {
        return type + ":" + rentRequestId;
    }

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
