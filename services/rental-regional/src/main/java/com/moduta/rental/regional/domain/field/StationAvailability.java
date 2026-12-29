package com.moduta.rental.regional.domain.field;

/** 대여소의 대여 가능 자전거 수 */
public record StationAvailability(String stationId, int availableCount) {}
