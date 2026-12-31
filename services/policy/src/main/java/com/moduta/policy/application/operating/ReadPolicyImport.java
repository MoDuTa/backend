package com.moduta.policy.application.operating;

import static com.moduta.policy.domain.PolicyError.POL_IMPORT_NOT_FOUND;

import com.moduta.common.web.user.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/** F-POL-17 이관 정책 비교 조회 (API-POL-21) */
@Service
@RequiredArgsConstructor
public class ReadPolicyImport {
    private final ImportReviews reviews;

    public JsonNode execute(CurrentUser actor, @Nullable String requestedTenant) {
        String tenant = reviews.scope(actor, "API-POL-21", requestedTenant);
        var latest = reviews.latest(tenant);
        if (!latest.ready()) throw POL_IMPORT_NOT_FOUND.failure();
        return latest.comparison();
    }
}
