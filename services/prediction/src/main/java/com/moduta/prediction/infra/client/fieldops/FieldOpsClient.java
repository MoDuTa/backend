package com.moduta.prediction.infra.client.fieldops;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.prediction.infra.client.fieldops.dto.OperationStatusClientResponse;
import org.springframework.web.service.annotation.GetExchange;

/** 같은 지역 field-ops의 내부 API. */
public interface FieldOpsClient {

    /** API-FOP-40. 센터를 고르지 않으면 모든 센터를 답한다. */
    @GetExchange("/internal/field-ops/operation-status")
    ApiResponse<OperationStatusClientResponse> getOperationStatus();
}
