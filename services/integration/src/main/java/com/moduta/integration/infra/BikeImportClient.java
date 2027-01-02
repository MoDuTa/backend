package com.moduta.integration.infra;

import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.PostExchange;
import tools.jackson.databind.JsonNode;

/** F-ITG-04 검증과 대여소 단계가 끝난 자전거만 같은 지역 Bike에 전달한다. */
public interface BikeImportClient {
    record Row(int rowNo, String sourceKey, String bikeType, String devicePublicKey) {}

    record Batch(String submissionId, String stage, int batchNo, int batchCount, List<Row> rows) {}

    record Resume(String stage, long resumeSeq, List<String> sourceKeys) {}

    @PostExchange("/internal/bike/import-jobs/{jobId}/batches")
    JsonNode submit(@PathVariable String jobId, @RequestHeader("Idempotency-Key") String key, @RequestBody Batch batch);

    @PostExchange("/internal/bike/import-jobs/{jobId}/resumptions")
    JsonNode resume(
            @PathVariable String jobId, @RequestHeader("Idempotency-Key") String key, @RequestBody Resume resume);

    @GetExchange("/internal/bike/import-jobs/{jobId}/results?stage=BIKE")
    JsonNode results(@PathVariable String jobId, @RequestParam(required = false) @Nullable String cursor);
}
