package com.moduta.bike.application;

import static com.moduta.bike.domain.BikeError.*;
import static com.moduta.common.tenant.TenantStatus.ENDED;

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
import java.time.Clock;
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
    private final Clock clock;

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
        try {
            if (states.blocked()) {
                return idem.execute(API, key, type, () -> {
                    var existing = bikes.registered(actor, key.value());
                    if (existing.isPresent()) return replay(existing.get(), type);
                    throw new BusinessException(BIK_REGISTRATION_BLOCKED);
                });
            }
        } catch (DataAccessException e) {
            throw new BusinessException(BIK_TENANT_UNAVAILABLE);
        }

        Source observed = input.source(tenant.status(), tenantId);
        try {
            apply.execute(observed.update());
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
                    || persisted.copy().latestChangeNo() > change.changeNo()
                    || current == null
                    || !current.equals(change.applied())) {
                throw new BusinessException(BIK_TENANT_UNAVAILABLE);
            }
            var reservation = persisted.copy().reservation();
            if (!observed.registrationAllowed()
                    || (reservation != null
                            && reservation.targetStatus() == ENDED
                            && reservation.isDue(clock.instant()))) {
                throw new BusinessException(BIK_REGISTRATION_BLOCKED);
            }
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
