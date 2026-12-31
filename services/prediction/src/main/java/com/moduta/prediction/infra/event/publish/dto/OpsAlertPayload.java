package com.moduta.prediction.infra.event.publish.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** EV-COM-01 운영 경보 요청 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class OpsAlertPayload {
    private final String alertType;
    private final String target;
    private final OffsetDateTime occurredAt;
    private final OffsetDateTime validUntil;
    private final String priority;
    private final String causeId;
    private final String businessId;
    private final Params params;

    /** 문구에 필요한 값 */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Params {
        private final String tenantId;
        private final List<Api> apis;
    }

    /** 이번 회차에 그 일이 생긴 API. 종류에 없는 항목은 뺀다. */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class Api {
        private final String api;
        private final @Nullable OffsetDateTime lastSuccessBaseAt;
        private final @Nullable OffsetDateTime firstFailedBaseAt;
        private final @Nullable String reason;
    }
}
