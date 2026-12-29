package com.moduta.rental.regional.domain.field;

/**
 * 대여소에 있는 회수 대상.
 *
 * @param stationId 놓여 있는 대여소. 자동 분실이면 분실 전 대여소
 * @param reason 점검(INSPECTION) 또는 자동 분실(AUTO_LOST)
 */
public record StationTarget(String bikeNo, String stationId, String reason) {}
