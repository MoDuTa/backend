package com.moduta.rental.regional.api.me.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/**
 * API-RNT-04 단말 증거 전달 응답.
 *
 * <p>{@code rental}, {@code returnDenyReason}, {@code lockIncomplete}는 반납 판정(F-RNT-03)과 임시잠금 해제(F-RNT-04)가 채운다. 구현하기 전에는
 * 그 증거를 미루므로 늘 비어 있다.
 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class DeliverDeviceEvidenceResponse {

    private final List<EvidenceResultResponse> results;
    private final @Nullable ReadRentRequestResponse rentRequest;
    private final @Nullable Object rental;
    private final @Nullable String returnDenyReason;

    @JsonProperty("isLockIncomplete")
    private final boolean lockIncomplete;
}
