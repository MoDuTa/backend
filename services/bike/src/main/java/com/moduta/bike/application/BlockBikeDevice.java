package com.moduta.bike.application;

import static com.moduta.bike.domain.BikeError.*;

import com.moduta.bike.domain.BikeNumber;
import com.moduta.bike.domain.BikeWriteRepository;
import com.moduta.bike.domain.DeviceBindings;
import com.moduta.bike.domain.DeviceBindings.Block;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.persistence.idempotency.IdempotentExecutor;
import com.moduta.common.persistence.idempotency.IdempotentResponse;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** F-BIK-03 API-BIK-20 지정한 사고 단말만 영구 차단. */
@Service
@RequiredArgsConstructor
public class BlockBikeDevice {
    private final DeviceBindings bindings;
    private final DeviceChanges changes;
    private final BikeWriteRepository bikes;
    private final IdempotentExecutor idem;

    public record Blocked(String bindingId, String incidentKind, OffsetDateTime incidentAt) {}

    public IdempotentResponse execute(IdempotencyKey key, Block block) {
        BikeNumber.requireRequestKey(key.value());
        BikeNumber.requireNumber(block.bikeNo());
        String actor = key.actor().id();
        return idem.execute("API-BIK-20", key, block, () -> {
            var existing = bindings.incident(actor, key.value());
            if (existing.isPresent()) {
                var saved = existing.get();
                if (!saved.bikeNo().equals(block.bikeNo())
                        || !saved.bindingId().equals(block.bindingId())
                        || !saved.incidentKind().equals(block.incidentKind()))
                    throw new BusinessException(BIK_KEY_CONFLICT);
                return DeviceChanges.ok(new Blocked(saved.bindingId(), saved.incidentKind(), saved.incidentAt()));
            }
            changes.requireLocal(block.bikeNo());
            var bike = bikes.lock(block.bikeNo()).orElseThrow(() -> new BusinessException(BIK_NOT_FOUND));
            var now = changes.now();
            var target = bindings.slots(bike.bikeId(), now).stream()
                    .filter(s -> s.bindingId().equals(block.bindingId()))
                    .findFirst()
                    .orElseThrow(() -> new BusinessException(BIK_BINDING_CONFLICT));
            bindings.block(block, actor, key.value(), now);
            if (target.keyState().equals("CURRENT")) bindings.holdPrevious(bike.bikeId(), block.incidentKind(), now);
            if (!target.keyState().equals("HELD")) changes.changed(block.bikeNo(), now);
            return DeviceChanges.ok(new Blocked(block.bindingId(), block.incidentKind(), now));
        });
    }
}
