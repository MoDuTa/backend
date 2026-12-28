package com.moduta.rental.regional.domain.device;

/**
 * 단말이 적은 시각(R-RNT-06). 단말은 실제 시각을 모른다.
 *
 * @param bootNo 부팅 번호
 * @param elapsedMs 그 부팅 뒤 지난 시간
 */
public record DeviceTime(long bootNo, long elapsedMs) {}
