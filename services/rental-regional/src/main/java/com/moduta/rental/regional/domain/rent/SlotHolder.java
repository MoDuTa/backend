package com.moduta.rental.regional.domain.rent;

/**
 * 이용자 선점 자리나 반영 대기 요금을 가진 대여 요청 또는 대여.
 *
 * @param number 대여 요청 번호. 대여 번호와 같다
 */
public record SlotHolder(String tenantId, String number) {}
