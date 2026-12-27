package com.moduta.policy.application.operating;

import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.persistence.idempotency.IdempotentResponse;
import com.moduta.common.web.user.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/** F-POL-07 지자체 운영 정책 등록·예약 관리 */
@Service
@RequiredArgsConstructor
public class ChangeOperatingPolicy {
    private final OperatingChanges changes;

    public IdempotentResponse execute(
            CurrentUser actor, JsonNode request, @Nullable String requestedTenant, @Nullable IdempotencyKey key) {
        return changes.execute(OperatingChanges.Type.POLICY, actor, request, requestedTenant, key);
    }
}
