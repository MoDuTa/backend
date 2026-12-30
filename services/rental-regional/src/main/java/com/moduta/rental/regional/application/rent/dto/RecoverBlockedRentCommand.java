package com.moduta.rental.regional.application.rent.dto;

import com.moduta.rental.regional.application.port.CentralSlotPort.BlockReason;
import com.moduta.rental.regional.domain.rent.SlotHolder;

/**
 * 새 대여를 막고 있는 자리나 반영 대기 요금.
 *
 * @param userId 막힌 이용자
 * @param blocker 막고 있는 대여 요청이나 대여
 */
public record RecoverBlockedRentCommand(String userId, BlockReason reason, SlotHolder blocker) {}
