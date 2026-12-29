package com.moduta.rental.regional.domain.field;

import java.time.OffsetDateTime;

/** 대여소 밖 회수 대상과 마지막 위치 */
public record OutsideTarget(
        String bikeNo, String reason, double latitude, double longitude, OffsetDateTime locatedAt) {}
