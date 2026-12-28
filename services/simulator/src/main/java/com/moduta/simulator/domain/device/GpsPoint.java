package com.moduta.simulator.domain.device;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

/** 가상 위치에서 잰 GPS 좌표 하나(R-SIM-03). */
public record GpsPoint(
        BigDecimal latitude, BigDecimal longitude, BigDecimal horizontalErrorM, OffsetDateTime measuredAt) {}
