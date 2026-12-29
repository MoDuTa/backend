package com.moduta.fieldops.application.scan.dto;

/** F-FOP-08 자전거별 현장 미발견 보고 요청 명령. */
public record NotFoundCommand(String driverId, String requestKey, String visitId, String bikeNo, String memo) {}
