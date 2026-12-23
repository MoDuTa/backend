package com.moduta.rental.regional.domain.rental;

/** 아직 끝나지 않은(이용 중·연체) 대여와 그 이용자 */
public record OpenRental(String rentalId, String userId) {}
