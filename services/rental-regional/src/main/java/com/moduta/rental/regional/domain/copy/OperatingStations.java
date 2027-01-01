package com.moduta.rental.regional.domain.copy;

import com.moduta.rental.regional.domain.device.Position;
import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/** 운영 중인 대여소. 비콘으로 대여소를 알 수 없는 잠금이 어느 대여소의 건인지 위치로 정한다(D-RNT-249). */
public record OperatingStations(List<Station> stations) {

    /** 잠근 곳이 이 안이면 그 대여소의 건으로 본다(기능명세서 0.5) */
    private static final int NEAR_M = 50;

    /** 50m보다 조금 먼 위도 차이(약 56m). 이보다 멀면 거리를 재지 않는다. */
    private static final BigDecimal NEAR_LATITUDE = new BigDecimal("0.0005");

    public record Station(String stationId, Position position) {}

    /** 50m 안에서 가장 가까운 대여소. 거리가 같으면 번호가 앞선 대여소다. */
    public Optional<String> findNearest(Position center) {
        return stations.stream()
                .filter(station -> isLatitudeNear(station.position(), center))
                .filter(station -> center.distanceTo(station.position()) <= NEAR_M)
                .min(Comparator.comparingDouble((Station station) -> center.distanceTo(station.position()))
                        .thenComparing(Station::stationId))
                .map(Station::stationId);
    }

    private static boolean isLatitudeNear(Position one, Position other) {
        return one.latitude().subtract(other.latitude()).abs().compareTo(NEAR_LATITUDE) <= 0;
    }
}
