package com.moduta.billing.infra.event.consume;

import com.moduta.billing.application.copy.ApplyPolicyChange;
import com.moduta.billing.application.copy.ApplyPolicyChange.Outcome;
import com.moduta.billing.application.copy.RestorePolicyCopy;
import com.moduta.billing.domain.copy.PassProduct;
import com.moduta.billing.domain.copy.PolicyChange;
import com.moduta.billing.domain.copy.PolicyVersion;
import com.moduta.billing.infra.event.consume.dto.LocalPolicyCanceledPayload;
import com.moduta.billing.infra.event.consume.dto.LocalPolicyChangedPayload;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-POL-01 정책 버전 전달과 EV-POL-03 예약 취소를 받아 F-BIL-14 이용권 상품 사본 갱신을 부른다. 두 이벤트가 한 토픽으로 온다. */
@Component
@RequiredArgsConstructor
public class LocalPolicyChangedHandler {

    private static final EventType<LocalPolicyChangedPayload> CHANGED =
            new EventType<>("EV-POL-01", 1, LocalPolicyChangedPayload.class);
    private static final EventType<LocalPolicyCanceledPayload> CANCELED =
            new EventType<>("EV-POL-03", 1, LocalPolicyCanceledPayload.class);

    private final EventProcessor events;
    private final ApplyPolicyChange applyPolicyChange;
    private final RestorePolicyCopy restorePolicyCopy;

    /**
     * 앞의 변경이 빠졌거나 현재 버전이 없으면 이벤트 처리 트랜잭션을 끝낸 뒤 원본의 전체를 받는다.
     *
     * <p>원본이 답하지 않았거나 다시 물을 때를 기다리는 중이면 그때의 대조가 채우므로 이벤트를 끝낸다(E2). 답했으면 한 번 더 반영해, 원본의 답이 이 이벤트의 바로 앞까지일 때도 놓치지 않는다.
     */
    @KafkaListener(topics = "central.policy.local-policy-changed")
    public void handle(EventEnvelope event) {
        Outcome outcome = apply(event);
        if (outcome == Outcome.DONE || !restorePolicyCopy.execute(Objects.requireNonNull(event.tenantId()))) {
            return;
        }
        if (outcome == Outcome.MISSING_BEFORE && apply(event) == Outcome.MISSING_BEFORE) {
            throw new IllegalStateException("원본의 답이 받은 변경보다 오래돼 다시 받습니다: " + event.eventId());
        }
    }

    private Outcome apply(EventEnvelope event) {
        if (event.is(CANCELED)) {
            return process(
                    event,
                    CANCELED,
                    payload -> PayloadReader.read(
                            event,
                            payload.getTenantId(),
                            tenantId -> PolicyChange.cancel(tenantId, payload.getChangeNo(), payload.getVersionId())));
        }
        return process(
                event,
                CHANGED,
                payload -> PayloadReader.read(
                        event, payload.getTenantId(), tenantId -> PolicyChange.deliver(tenantId, toVersion(payload))));
    }

    private <T> Outcome process(EventEnvelope event, EventType<T> type, Function<T, PolicyChange> convert) {
        Outcome[] outcome = {Outcome.DONE};
        events.process(event, type, payload -> outcome[0] = applyPolicyChange.execute(convert.apply(payload)));
        return outcome[0];
    }

    private static PolicyVersion toVersion(LocalPolicyChangedPayload payload) {
        @Nullable List<LocalPolicyChangedPayload.Product> products = payload.getProducts();
        return PolicyVersion.of(
                payload.getVersionId(),
                payload.getChangeNo(),
                payload.getEffectiveAt(),
                payload.getRefundDays(),
                payload.getRefundType(),
                products == null
                        ? null
                        : products.stream()
                                .map(LocalPolicyChangedHandler::toProduct)
                                .toList());
    }

    private static PassProduct toProduct(LocalPolicyChangedPayload.@Nullable Product product) {
        if (product == null) {
            throw new IllegalArgumentException("정책 버전에 빈 상품이 있습니다");
        }
        return PassProduct.of(
                product.getProductCode(),
                product.getProductName(),
                product.getPrice(),
                product.getRideMinutes(),
                product.getValidityDays(),
                product.getSaleStatus());
    }
}
