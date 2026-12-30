package com.moduta.rental.regional.infra.client.billing;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.rental.regional.application.port.PassPort;
import com.moduta.rental.regional.domain.rent.PassEligibility;
import com.moduta.rental.regional.domain.rent.PassEligibility.Pass;
import com.moduta.rental.regional.domain.rent.PassRejection;
import com.moduta.rental.regional.domain.rent.RentRequest;
import com.moduta.rental.regional.infra.client.billing.dto.EligibilityClientResponse;
import com.moduta.rental.regional.infra.client.billing.dto.PassUsageClientRequest;
import com.moduta.rental.regional.infra.client.billing.dto.PassUsageClientResponse;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** billing의 대여 자격과 이용권 사용 표시(API-BIL-20~22). */
@Component
@RequiredArgsConstructor
class BillingClientAdapter implements PassPort {

    /** 사전 확인의 사유(API-BIL-20)와 사용 표시의 오류 코드(API-BIL-21)를 같은 뜻으로 옮긴다(API 명세서 3.28). */
    private static final Map<String, PassRejection> REJECTIONS = Map.ofEntries(
            Map.entry("ARREARS", PassRejection.ARREARS),
            Map.entry("BIL_ARREARS_RESTRICTED", PassRejection.ARREARS),
            Map.entry("WITHDRAWAL_IN_PROGRESS", PassRejection.WITHDRAWAL_IN_PROGRESS),
            Map.entry("BIL_WITHDRAWAL_IN_PROGRESS", PassRejection.WITHDRAWAL_IN_PROGRESS),
            Map.entry("PASS_NOT_FOUND", PassRejection.PASS_REQUIRED),
            Map.entry("PASS_EXPIRED", PassRejection.PASS_REQUIRED),
            Map.entry("BIL_PASS_NOT_USABLE", PassRejection.PASS_REQUIRED),
            Map.entry("BIL_PASS_EXPIRED", PassRejection.PASS_REQUIRED),
            Map.entry("PASS_REFUNDING", PassRejection.PASS_REFUNDING),
            Map.entry("BIL_PASS_REFUNDING", PassRejection.PASS_REFUNDING),
            Map.entry("BIL_USAGE_RELEASED", PassRejection.USAGE_CLOSED),
            Map.entry("BIL_KEY_CONFLICT", PassRejection.USAGE_CLOSED));

    private final BillingClient client;
    private final DeploymentNames names;

    @Override
    public PassEligibility getEligibility(String userId) {
        EligibilityClientResponse data =
                client.getEligibility(userId, tenantId()).data();
        @Nullable Boolean isEligible = data.getEligible();
        @Nullable String passId = data.getPassId();
        @Nullable Integer rideMinutes = data.getRideMinutes();
        if (Boolean.TRUE.equals(isEligible) && passId != null && rideMinutes != null && rideMinutes > 0) {
            return new PassEligibility(null, new Pass(passId, rideMinutes));
        }
        @Nullable String reason = data.getRejectReason();
        @Nullable PassRejection rejection = reason == null ? null : REJECTIONS.get(reason);
        if (!Boolean.FALSE.equals(isEligible) || rejection == null) {
            throw new IllegalArgumentException("대여 자격의 값이 계약과 다릅니다: " + isEligible + ", " + reason);
        }
        return new PassEligibility(rejection, null);
    }

    @Override
    public Optional<PassRejection> mark(RentRequest request, String userId) {
        PassUsageClientRequest body = PassUsageClientRequest.builder()
                .rentRequestId(request.rentRequestId())
                .userId(userId)
                .tenantId(tenantId())
                .passId(request.passId())
                .build();
        PassUsageClientResponse data;
        try {
            data = client.mark(request.rentRequestId(), body).data();
        } catch (RemoteCallException e) {
            return Optional.of(REJECTIONS.entrySet().stream()
                    .filter(entry -> e.hasCode(entry.getKey()))
                    .map(Map.Entry::getValue)
                    .findFirst()
                    .orElseThrow(() -> e));
        }
        // 해제 대기인 요청이 사용 확정이나 무효로 끝나 있으면 이 요청으로는 더 진행할 수 없다
        return isMarked(data) ? Optional.empty() : Optional.of(PassRejection.USAGE_CLOSED);
    }

    @Override
    public Optional<Boolean> findMarked(String rentRequestId) {
        try {
            return Optional.of(isMarked(client.getUsage(rentRequestId).data()));
        } catch (RemoteCallException e) {
            if (e.hasCode("BIL_USAGE_NOT_FOUND")) {
                return Optional.empty();
            }
            throw e;
        }
    }

    private static boolean isMarked(PassUsageClientResponse data) {
        return switch (data.getStatus()) {
            case "MARKED" -> true;
            case "USED", "RELEASED", "INVALID" -> false;
            case null, default -> throw new IllegalArgumentException("이용권 사용 표시의 상태가 계약과 다릅니다: " + data.getStatus());
        };
    }

    private String tenantId() {
        return names.tenantId().orElseThrow().value();
    }
}
