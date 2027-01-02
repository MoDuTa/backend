package com.moduta.rental.regional.domain.copy;

import com.moduta.rental.regional.domain.device.Position;

/** 비콘이 설치된 대여소의 사본 값. */
public record BeaconStation(String stationId, String status, Position position) {

    public boolean isOperating() {
        return status.equals("OPERATING");
    }
}
