package com.moduta.simulator.domain.device;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * 일괄 놓기 대상 대여소.
 *
 * @param capacity 거치대 수
 * @param placedCount 지금 놓인 가상 자전거 수
 */
public record StationSpace(String stationId, int capacity, int placedCount) {

    /**
     * 가장 적게 놓인 대여소부터 한 대씩 나눈다(F-SIM-02 A1). 거치대 수를 넘는 단말은 결과에 없다.
     *
     * @return 단말 번호별 놓을 대여소
     */
    public static Map<String, String> distribute(List<StationSpace> stations, List<String> deviceIds) {
        PriorityQueue<StationSpace> open = new PriorityQueue<>(
                Comparator.comparingInt(StationSpace::placedCount).thenComparing(StationSpace::stationId));
        stations.stream().filter(StationSpace::hasRoom).forEach(open::add);
        Map<String, String> assigned = new LinkedHashMap<>();
        for (String deviceId : deviceIds) {
            StationSpace station = open.poll();
            if (station == null) {
                break;
            }
            assigned.put(deviceId, station.stationId());
            StationSpace next = new StationSpace(station.stationId(), station.capacity(), station.placedCount() + 1);
            if (next.hasRoom()) {
                open.add(next);
            }
        }
        return assigned;
    }

    private boolean hasRoom() {
        return placedCount < capacity;
    }
}
