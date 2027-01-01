package com.moduta.rental.regional.domain.device;

import com.moduta.rental.regional.domain.permit.SignedText;
import org.jspecify.annotations.Nullable;

/**
 * 같은 식별번호를 광고한 기기 하나의 결과.
 *
 * @param rssi 신호 세기(dBm)
 * @param lastResponse 서명이 틀린 마지막 응답. 응답이 없었으면 null
 */
public record CandidateResult(int rssi, @Nullable SignedText lastResponse) {}
