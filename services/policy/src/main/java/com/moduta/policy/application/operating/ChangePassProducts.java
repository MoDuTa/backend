package com.moduta.policy.application.operating;

import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.persistence.idempotency.IdempotentResponse;
import com.moduta.common.web.user.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/** F-POL-08 이용권 상품 일괄 변경 */
@Service
@RequiredArgsConstructor
public class ChangePassProducts {
    private final OperatingChanges changes;

    public IdempotentResponse execute(
            CurrentUser actor, JsonNode request, @Nullable String requestedTenant, @Nullable IdempotencyKey key) {
        return changes.execute(OperatingChanges.Type.PRODUCTS, actor, request, requestedTenant, key);
    }
}
