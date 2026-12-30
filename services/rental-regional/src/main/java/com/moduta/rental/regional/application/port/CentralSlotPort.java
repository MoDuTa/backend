package com.moduta.rental.regional.application.port;

import com.moduta.rental.regional.domain.rent.SlotAnswer;
import com.moduta.rental.regional.domain.rent.SlotHolder;
import com.moduta.rental.regional.domain.rent.SlotState;

/** 중앙 rental이 가진 이용자 선점 자리와 반영 대기 요금. 응답이 없으면 {@code RemoteCallException}을 던진다. */
public interface CentralSlotPort {

    /** 다른 지역의 건에 막힌 까닭 */
    enum BlockReason {
        SLOT,
        FEE_PENDING
    }

    /** API-RNT-47 */
    SlotState getSlot(String userId);

    /** API-RNT-48 첫 승인의 자리 잡기 */
    SlotAnswer occupy(String userId, String rentRequestId);

    /**
     * API-RNT-49 신고나 실패로 비운 자리 다시 잡기.
     *
     * @param slotSeq 부르기 전에 올려 저장한 자리 차수(D-RNT-211)
     */
    SlotAnswer reoccupy(String userId, String rentRequestId, int slotSeq);

    /** API-RNT-50 막고 있는 건의 원래 지역에 유실된 이벤트를 다시 보내 달라고 맡긴다. */
    void requestRecovery(String userId, BlockReason reason, SlotHolder blocker);
}
