package com.moduta.account.infra.client;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.common.core.response.ApiResponse;
import java.time.Instant;
import java.util.List;
import org.springframework.web.bind.annotation.RequestBody;

/** F-ACC-01 시민 가입 동의 기록 */
public interface PolicyClient {
    record Choice(String versionId, String itemCode, Boolean isAgreed) {}

    record Request(
            String flowType,
            String flowId,
            String presentationId,
            String signupRequestId,
            String accountId,
            List<Choice> choices) {}

    record Recorded(String signupRequestId, String accountId, String status, Instant agreedAt) {}

    @org.springframework.web.service.annotation.PostExchange("/internal/policy/signup-consents")
    ApiResponse<Recorded> record(@RequestBody Request request);
}
