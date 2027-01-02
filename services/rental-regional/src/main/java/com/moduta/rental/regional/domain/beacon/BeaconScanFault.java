package com.moduta.rental.regional.domain.beacon;

import com.moduta.rental.regional.domain.copy.OperatingStations;
import com.moduta.rental.regional.domain.lock.DenyReason;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 하루 동안 여러 대여소에서 비콘을 인식하지 못한 자전거(D-RNT-61). 대여소의 비콘보다 단말이 고장 났을 가능성이 크다.
 *
 * @param date 잠금을 판정한 한국 날짜
 * @param locks 대여소마다 그날 처음 비콘 없이 잠근 판정. 잠근 순서다
 */
public record BeaconScanFault(String bikeNo, LocalDate date, List<StationLock> locks) {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    /** 의심하는 서로 다른 대여소의 수(기능명세서 0.5, D-RNT-251) */
    private static final int STATION_COUNT = 3;

    public record StationLock(String stationId, long judgementId) {}

    private record BikeDay(String bikeNo, LocalDate date) {}

    /**
     * 기준을 채운 자전거와 날짜.
     *
     * @param denials 볼 날짜들의 잠금. 판정한 순서다
     */
    public static List<BeaconScanFault> findAll(List<BeaconDenial> denials, OperatingStations stations) {
        Map<BikeDay, List<BeaconDenial>> byBike = new LinkedHashMap<>();
        for (BeaconDenial denial : denials) {
            if (denial.reason() == DenyReason.NO_BEACON) {
                LocalDate date = denial.judgedAt().atZoneSameInstant(KOREA).toLocalDate();
                byBike.computeIfAbsent(new BikeDay(denial.bikeNo(), date), day -> new ArrayList<>())
                        .add(denial);
            }
        }
        return byBike.entrySet().stream()
                .filter(entry -> entry.getValue().size() >= STATION_COUNT)
                .map(entry -> new BeaconScanFault(
                        entry.getKey().bikeNo(), entry.getKey().date(), firstLocks(entry.getValue(), stations)))
                .filter(fault -> fault.locks().size() >= STATION_COUNT)
                .toList();
    }

    private static List<StationLock> firstLocks(List<BeaconDenial> denials, OperatingStations stations) {
        Map<String, StationLock> first = new LinkedHashMap<>();
        for (BeaconDenial denial : denials) {
            stations.findNearest(denial.center())
                    .ifPresent(stationId ->
                            first.putIfAbsent(stationId, new StationLock(stationId, denial.judgementId())));
        }
        return List.copyOf(first.values());
    }
}
