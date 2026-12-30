package com.moduta.rental.regional.domain.rent;

import org.jspecify.annotations.Nullable;

/**
 * 중앙 rental이 답한 이용자의 자리와 반영 대기 요금(API-RNT-47).
 *
 * @param occupant 자리를 차지한 대여 요청이나 대여. 비었거나 탈퇴 잠금이면 null
 * @param pendingFee 요금 반영을 기다리는 대여. 없으면 null
 */
public record SlotState(
        boolean isWithdrawLocked,
        @Nullable SlotHolder occupant,
        @Nullable SlotHolder pendingFee) {}
