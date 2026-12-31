package com.moduta.rental.regional.application.rent.dto;

import com.moduta.rental.regional.application.port.CentralSlotPort.BlockReason;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 중앙 rental이 맡긴 재전송 요청 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ResendLostEventCommand {

    /** 막힌 이용자 */
    private final String userId;

    private final BlockReason reason;

    /** 막고 있는 이 지역의 대여 요청이나 대여 */
    private final String rentRequestId;
}
