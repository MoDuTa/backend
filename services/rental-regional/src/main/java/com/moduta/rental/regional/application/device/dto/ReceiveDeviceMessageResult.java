package com.moduta.rental.regional.application.device.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 단말에 돌려줄 사건 처리 결과 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ReceiveDeviceMessageResult {
    /** 확인 순번. 단말은 이 순번까지 기록을 지운다. */
    private final long ackSeq;
    /** 서명이나 소속이 틀려 버린 사건 순번 */
    private final List<Long> discardedSeqs;
}
