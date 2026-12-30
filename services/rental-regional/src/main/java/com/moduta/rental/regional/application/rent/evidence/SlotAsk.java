package com.moduta.rental.regional.application.rent.evidence;

import com.moduta.rental.regional.domain.rent.RentRequestStatus;

/**
 * 중앙 rental에 비운 자리를 다시 잡아 달라고 하는 요청.
 *
 * @param status 요청할 때의 대여 요청 상태. 답을 받은 뒤 그대로일 때만 답을 쓴다(D-RNT-211)
 * @param slotSeq 요청하기 전에 올려 저장한 자리 차수
 * @param attempt 같은 대여 요청의 몇 번째 요청인지
 */
record SlotAsk(String userId, String rentRequestId, RentRequestStatus status, int slotSeq, int attempt) {}
