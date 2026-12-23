package com.moduta.bike.application;

import static com.moduta.bike.domain.BikeError.*;

import com.moduta.bike.application.TenantStatusInput.Source;
import com.moduta.bike.application.port.BikeAssetEvents;
import com.moduta.bike.application.port.TenantSource;
import com.moduta.bike.domain.BikeNumber;
import com.moduta.bike.domain.BikeType;
import com.moduta.bike.domain.BikeWriteRepository;
import com.moduta.bike.domain.BikeWriteRepository.Registration;
import com.moduta.bike.domain.copy.TenantBikeRepository;
import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.persistence.idempotency.IdempotentExecutor;
import com.moduta.common.persistence.idempotency.IdempotentResponse;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

/** F-BIK-01 자전거 신규 등록. 최초 요청 기록은 공통 키 정리 뒤에도 남는다. */
@Service
@RequiredArgsConstructor
public class RegisterBike {
    private static final String API = "API-BIK-01";

    public record Result(String bikeId, String bikeNo) {}

    private final DeploymentNames deployment;
    private final IdempotentExecutor idem;
    private final BikeWriteRepository bikes;
    private final BusinessNumbers numbers;
    private final BikeAssetEvents events;
    private final TenantBikeRepository states;
    private final TenantSource tenant;
    private final TenantStatusInput input;
    private final ApplyTenantStatus apply;

    public IdempotentResponse execute(IdempotencyKey key, @Nullable String inputType) {
        BikeNumber.requireRequestKey(key.value());
        BikeType type = BikeType.fromInput(inputType);
        String tenantId = deployment.tenantId().orElseThrow().value();
        String actor = key.actor().id();
        var cached = idem.find(API, key, type);
        if (cached.isPresent()) return cached.get();
        var previous = bikes.registered(actor, key.value());
        if (previous.isPresent()) return replay(previous.get(), type);

        // 일시적인 원본 장애 뒤에도 공통 멱등 키와 최초 정규화한 요청을 비교한다.
        var claim = idem.execute(API, key, type, () -> IdempotentResponse.temporary(202, null));
        if (claim.isConfirmed()) return claim;
        Source observed;
        try {
            if (states.blocked()) throw new BusinessException(BIK_REGISTRATION_BLOCKED);
            observed = input.source(tenant.status(), tenantId);
            apply.execute(observed.update());
        } catch (BusinessException e) {
            if (e.getErrorCode() != BIK_REGISTRATION_BLOCKED) throw e;
            // 실제 종료 또는 원본의 미등록 응답도 동시 등록이 먼저 확정됐으면 그 결과를 따른다.
            return idem.execute(API, key, type, () -> {
                var existing = bikes.registered(actor, key.value());
                if (existing.isPresent()) return replay(existing.get(), type);
                throw e;
            });
        } catch (DataAccessException e) {
            throw new BusinessException(BIK_TENANT_UNAVAILABLE);
        }
        return idem.execute(API, key, type, () -> {
            var confirmed = bikes.registered(actor, key.value());
            if (confirmed.isPresent()) return replay(confirmed.get(), type);
            requireRegistration(observed);
            var bike = bikes.insert(numbers.nextUuid().toString(), tenantId, type, actor, key.value());
            events.registered(tenantId, bike.bikeNo());
            return created(bike);
        });
    }

    private void requireRegistration(Source observed) {
        try {
            states.lockForRegistration();
            if (states.blocked()) throw new BusinessException(BIK_REGISTRATION_BLOCKED);
            var persisted = states.state().orElseThrow(() -> new BusinessException(BIK_TENANT_UNAVAILABLE));
            var current = persisted.copy().current();
            var change = observed.update().change();
            if (persisted.recheck()
                    || persisted.copy().latestChangeNo() != change.changeNo()
                    || !Objects.equals(persisted.copy().reservation(), change.reservation())
                    || current == null
                    || !current.equals(change.applied())) {
                throw new BusinessException(BIK_TENANT_UNAVAILABLE);
            }
            // 종료 예정은 Tenant가 checkedAt에 판정한다. Bike는 실제 종료 이력만 다시 확인한다.
            if (!observed.registrationAllowed()) throw new BusinessException(BIK_REGISTRATION_BLOCKED);
        } catch (DataAccessException e) {
            throw new BusinessException(BIK_TENANT_UNAVAILABLE);
        }
    }

    private static IdempotentResponse replay(Registration registered, BikeType requested) {
        if (registered.initialType() != requested) throw new BusinessException(BIK_KEY_CONFLICT);
        return created(registered);
    }

    private static IdempotentResponse created(Registration bike) {
        return IdempotentResponse.confirmed(201, ApiResponse.of(new Result(bike.bikeId(), bike.bikeNo())));
    }
}
