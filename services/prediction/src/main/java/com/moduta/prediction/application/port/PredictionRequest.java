package com.moduta.prediction.application.port;

import com.moduta.prediction.domain.refresh.RefreshInput;

/** API 하나에 보낼 요청. 다시 시도할 때도 같은 요청 번호와 정책 순번을 쓴다. */
public record PredictionRequest(String requestId, long policySeq, String bundleVersion, RefreshInput input) {}
