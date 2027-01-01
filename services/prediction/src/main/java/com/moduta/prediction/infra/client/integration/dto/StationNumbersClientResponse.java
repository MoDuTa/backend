package com.moduta.prediction.infra.client.integration.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * API-ITG-11 응답. 쓰는 필드만 둔다.
 *
 * <p>번호가 null인 것은 '번호 없음'이고 필드가 빠진 것은 잘못된 응답이다. 둘을 가리려고 생성자로 받는다. 빠진 것을 null로 읽으면 저장한 번호를 모두 지운다.
 */
public record StationNumbersClientResponse(
        @JsonProperty(required = true) @Nullable List<@Nullable Station> stations) {

    public record Station(
            @JsonProperty(required = true) @Nullable String stationId,
            @JsonProperty(required = true) @Nullable String stationNo) {}
}
