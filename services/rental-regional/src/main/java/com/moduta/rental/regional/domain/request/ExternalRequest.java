package com.moduta.rental.regional.domain.request;

import java.time.OffsetDateTime;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * report, field-ops, bike가 번호를 붙여 보낸 요청.
 *
 * @param observedAt 스캔하거나 신고한 시각. 미발견과 위치 정정은 관리자가 현장을 확인한 시각
 * @param contentHash 같은 번호로 다른 내용이 왔는지 대조할 해시(D-RNT-195·234)
 */
public record ExternalRequest(
        ExternalRequestType type,
        String requestId,
        String bikeNo,
        @Nullable OffsetDateTime observedAt,
        String contentHash) {

    /**
     * 받은 값으로 만든다.
     *
     * @param contents 해시에 넣을 나머지 값. 종류마다 ERD 3.21에 적힌 순서로 넘긴다
     */
    public static ExternalRequest of(
            ExternalRequestType type,
            String requestId,
            String bikeNo,
            @Nullable OffsetDateTime observedAt,
            @Nullable Object... contents) {
        @Nullable
        Object[] hashed = Stream.concat(Stream.of(bikeNo), Stream.of(contents)).toArray();
        return new ExternalRequest(type, requestId, bikeNo, observedAt, ContentHash.of(hashed));
    }
}
