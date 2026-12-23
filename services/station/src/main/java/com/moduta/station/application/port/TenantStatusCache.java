package com.moduta.station.application.port;

import java.util.Optional;
import tools.jackson.databind.JsonNode;

/** F-STN-01 시민 지도에서 대여소 찾기. Tenant가 발행한 지역별 공개 상태만 읽는다. */
public interface TenantStatusCache {
    Optional<JsonNode> find(String tenantId);
}
