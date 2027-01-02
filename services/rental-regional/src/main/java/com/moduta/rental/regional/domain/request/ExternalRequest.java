package com.moduta.rental.regional.domain.request;

import java.time.OffsetDateTime;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * report, field-ops, bike가 번호를 붙여 보낸 요청.
 *
 * @param bikeNo 대상 자전거. 신고한 대여를 찾지 못했으면 없다
 * @param observedAt 스캔하거나 신고한 시각. 미발견, 위치 정정, 신고 처리 결정은 관리자가 현장을 확인한 시각
 * @param contentHash 같은 번호로 다른 내용이 왔는지 대조할 해시(D-RNT-195·234)
 */
public record ExternalRequest(
        ExternalRequestType type,
        String requestId,
        @Nullable String bikeNo,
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

    /**
     * 대여 요청이나 대여를 가리키는 신고와 그 처리 결정. 자전거는 요청에 없고 저장된 대여에서 읽은 값이라 해시에 넣지 않는다.
     *
     * @param contents 해시에 넣을 값. 종류마다 ERD 3.21에 적힌 순서로 넘긴다
     */
    public static ExternalRequest ofRental(
            ExternalRequestType type,
            String requestId,
            @Nullable String bikeNo,
            @Nullable OffsetDateTime observedAt,
            @Nullable Object... contents) {
        return new ExternalRequest(type, requestId, bikeNo, observedAt, ContentHash.of(contents));
    }
}
