package com.moduta.rental.regional.infra.client.central.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-53 응답. 쓰는 필드만 둔다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class VerificationClientResponse {
    private @Nullable Integer verifyRound;
    private @Nullable Integer sourceCount;
    private @Nullable Integer receivedCount;
    private @Nullable Integer missingCount;
    private @Nullable Integer mismatchCount;
    private @Nullable List<String> missingIds;
    private @Nullable List<String> mismatchIds;
    private @Nullable QueryResults queryResults;

    @JsonProperty("isPassed")
    private @Nullable Boolean passed;

    /** 권한별 조회 결과 */
    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class QueryResults {
        private @Nullable RoleResult citizen;
        private @Nullable RoleResult tenantAdmin;
        private @Nullable RoleResult centralAdmin;
    }

    /** 한 권한의 조회 결과 */
    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class RoleResult {
        @JsonProperty("isSuccess")
        private @Nullable Boolean success;
    }
}
