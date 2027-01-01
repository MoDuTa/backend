package com.moduta.rental.regional.domain.anomaly;

import com.moduta.rental.regional.domain.beacon.BeaconScanFault;
import com.moduta.rental.regional.domain.beacon.BeaconSuspicion;
import com.moduta.rental.regional.domain.station.StationStock;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * 관리자가 볼 이상 건.
 *
 * @param bikeNo 모르는 대여 번호처럼 자전거를 알 수 없으면 null
 * @param stationId 관련 대여소
 * @param relatedId 관련 번호(대여 번호 등)
 * @param dedupeKey 한 번만 남겨야 하는 이상 건의 키. 사건처럼 한 번만 처리하는 것에서 남기면 null
 * @param evidence 근거. 종류마다 항목이 다르다
 */
public record Anomaly(
        AnomalyType type,
        @Nullable String bikeNo,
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

    /** 그 차수를 billing이 최종 거절했다. 대여·차수마다 한 건이다(D-RNT-74) */
    public static Anomaly feeRejected(
            String rentalId, String bikeNo, int revision, Map<String, Object> evidence, OffsetDateTime occurredAt) {
        return new Anomaly(
                AnomalyType.FEE_REJECTED, bikeNo, null, rentalId, rentalId + ":" + revision, evidence, occurredAt);
    }

    /** 요금 반영 지연이나 모르는 대여 번호. 종류·대여·차수마다 한 건이다(D-RNT-231·233) */
    public static Anomaly perRevision(
            AnomalyType type,
            @Nullable String bikeNo,
            String rentalId,
            int revision,
            Map<String, Object> evidence,
            OffsetDateTime occurredAt) {
        String dedupeKey = "%s:%s:%d".formatted(type, rentalId, revision);
        return new Anomaly(type, bikeNo, null, rentalId, dedupeKey, evidence, occurredAt);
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

    /**
     * LTE 음영 의심. 대여소마다 하루에 한 건이다(D-RNT-98).
     *
     * @param lastRepeatedAt 가장 늦은 LTE 반복 끊김이 생긴 때. 지금 날짜로 가리면 새로 끊긴 자전거가 없어도 날마다 남는다(D-RNT-244)
     */
    public static Anomaly lteShadow(
            String stationId, OffsetDateTime lastRepeatedAt, Map<String, Object> evidence, OffsetDateTime occurredAt) {
        AnomalyType type = AnomalyType.LTE_SHADOW;
        String dedupeKey = "%s:%s:%s"
                .formatted(
                        type, stationId, lastRepeatedAt.atZoneSameInstant(KOREA).toLocalDate());
        return new Anomaly(type, null, stationId, null, dedupeKey, evidence, occurredAt);
    }

    /**
     * 재고 수량 어긋남. 대여소와 바로잡은 차수마다 한 건이다(D-RNT-107).
     *
     * @param savedCount 저장돼 있던 수량
     * @param corrected 다시 센 값으로 바로잡은 재고
     */
    public static Anomaly stockMismatch(int savedCount, StationStock corrected) {
        AnomalyType type = AnomalyType.STOCK_MISMATCH;
        String dedupeKey = "%s:%s:%d".formatted(type, corrected.stationId(), corrected.stockSeq());
        Map<String, Object> evidence = Map.of(
                "savedCount", savedCount,
                "recountedCount", corrected.availableCount(),
                "stockSeq", corrected.stockSeq());
        return new Anomaly(type, null, corrected.stationId(), null, dedupeKey, evidence, corrected.changedAt());
    }

    /** 비콘 이상 의심. 대여소·이상 종류·점검 기준일마다 한 건이다(D-RNT-250). */
    public static Anomaly beaconSuspect(BeaconSuspicion suspicion, OffsetDateTime occurredAt) {
        AnomalyType type = AnomalyType.BEACON_SUSPECT;
        String dedupeKey =
                "%s:%s:%s:%s".formatted(type, suspicion.stationId(), suspicion.faultKind(), suspicion.checkDate());
        Map<String, Object> evidence = Map.of(
                "faultKind", suspicion.faultKind(),
                "judgementIds", suspicion.judgementIds(),
                "bikeNos", suspicion.bikeNos(),
                "lastJudgedAt", suspicion.lastJudgedAt());
        return new Anomaly(type, null, suspicion.stationId(), null, dedupeKey, evidence, occurredAt);
    }

    /** 단말 비콘 인식 이상. 자전거와 잠근 날짜마다 한 건이다(D-RNT-251). */
    public static Anomaly beaconScanFault(BeaconScanFault fault, OffsetDateTime occurredAt) {
        AnomalyType type = AnomalyType.BEACON_SCAN_FAULT;
        String dedupeKey = "%s:%s:%s".formatted(type, fault.bikeNo(), fault.date());
        Map<String, Object> evidence = Map.of(
                "date", fault.date(),
                "stationIds",
                        fault.locks().stream()
                                .map(BeaconScanFault.StationLock::stationId)
                                .toList(),
                "judgementIds",
                        fault.locks().stream()
                                .map(lock -> String.valueOf(lock.judgementId()))
                                .toList());
        return new Anomaly(type, fault.bikeNo(), null, null, dedupeKey, evidence, occurredAt);
    }

    /** 미회수가 된 한 번에 발견된 지자체마다 한 건만 남는 이상 건(D-RNT-239) */
    public static Anomaly foundInOtherTenant(
            String bikeNo,
            OffsetDateTime unrecoveredAt,
            String tenantId,
            Map<String, Object> evidence,
            OffsetDateTime occurredAt) {
        AnomalyType type = AnomalyType.FOUND_OTHER_TENANT;
        String dedupeKey = "%s:%s:%s:%s".formatted(type, bikeNo, unrecoveredAt.toInstant(), tenantId);
        return new Anomaly(type, bikeNo, null, null, dedupeKey, evidence, occurredAt);
    }
}
