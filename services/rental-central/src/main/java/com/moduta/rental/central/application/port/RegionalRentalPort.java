package com.moduta.rental.central.application.port;

import com.moduta.rental.central.domain.slot.BlockReason;

/** 지역 rental */
public interface RegionalRentalPort {

    /**
     * 막고 있는 대여의 자리 해제나 요금 확정을 다시 보내 달라고 요청한다(API-RNT-46).
     *
     * @param tenantId 그 대여의 지자체
     * @throws com.moduta.common.core.error.RemoteCallException 응답이 없거나 오류로 답했을 때
     */
    ResendResult requestResend(String tenantId, String userId, BlockReason blockReason, String rentRequestId);

    /** 지역 rental의 답 */
    enum ResendResult {
        /** 다시 보냄 */
        RESENT,
        /** 아직 끝나지 않았거나 요금이 확정되지 않아 보내지 않음 */
        NOT_ELIGIBLE,
        /** 조금 전에 이미 보냄 */
        THROTTLED
    }
}
