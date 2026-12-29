package com.moduta.integration.infra;

import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-ITG-04의 공통 제출 형식을 F-BIK-07의 묶음과 재개 요청으로 변환한다. */
@Component
@RequiredArgsConstructor
public class BikeAssetGateway {
    private final BikeImportClient client;
    private final JsonMapper mapper;

    public JsonNode send(String jobId, String operation, String key, JsonNode body) {
        return switch (operation) {
            case "batches" -> client.submit(jobId, key, mapper.treeToValue(body, BikeImportClient.Batch.class));
            case "resumptions" -> client.resume(jobId, key, mapper.treeToValue(body, BikeImportClient.Resume.class));
            default -> throw new IllegalArgumentException("자전거 일괄 등록 경로");
        };
    }

    public JsonNode results(String jobId, String stage, @Nullable String cursor) {
        if (!"BIKE".equals(stage)) throw new IllegalArgumentException("자전거 등록 단계");
        return client.results(jobId, cursor);
    }
}
