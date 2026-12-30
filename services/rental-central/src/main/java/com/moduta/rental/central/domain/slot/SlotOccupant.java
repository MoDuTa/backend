package com.moduta.rental.central.domain.slot;

import java.time.OffsetDateTime;

/**
 * 자리를 차지한 대여 요청이나 대여.
 *
 * @param rentRequestId 대여 요청 번호. 대여 번호와 같다
 * @param occupiedAt 자리에 들어온 시각
 */
public record SlotOccupant(String tenantId, String rentRequestId, OffsetDateTime occupiedAt) {}
