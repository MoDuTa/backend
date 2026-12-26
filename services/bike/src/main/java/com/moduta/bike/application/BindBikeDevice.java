package com.moduta.bike.application;

import static com.moduta.bike.domain.BikeError.*;

import com.moduta.bike.domain.BikeNumber;
import com.moduta.bike.domain.DeviceBindings;
import com.moduta.bike.domain.DeviceBindings.Change;
import com.moduta.bike.domain.DeviceBindings.Slot;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.idempotency.IdempotentExecutor;
import com.moduta.common.persistence.idempotency.IdempotentResponse;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** F-BIK-03 API-BIK-07 단말 연결·교체. */
@Service
@RequiredArgsConstructor
public class BindBikeDevice {
    private final DeviceBindings bindings;
    private final DeviceChanges changes;
    private final BusinessNumbers numbers;
    private final IdempotentExecutor idem;

    public record Saved(
            String status,
            String bikeNo,
            @Nullable OffsetDateTime previousKeyExpiresAt,
            @Nullable OffsetDateTime replaceableAt) {}

    public IdempotentResponse execute(IdempotencyKey key, Change change, boolean configured) {
        BikeNumber.requireRequestKey(key.value());
        BikeNumber.requireNumber(change.bikeNo());
        return idem.execute("API-BIK-07", key, change, () -> {
            changes.requireLocal(change.bikeNo());
            var owners = bindings.lockOwners(change);
            var bike = owners.stream()
                    .filter(b -> b.bikeNo().equals(change.bikeNo()))
                    .findFirst()
                    .orElseThrow(() -> new BusinessException(BIK_NOT_FOUND));
            var now = changes.now();
            var slots = bindings.slots(bike.bikeId(), now);
            String current = slots.stream()
                    .filter(s -> s.keyState().equals("CURRENT"))
                    .map(Slot::bindingId)
                    .findFirst()
                    .orElse(null);
            if (!Objects.equals(current, change.expectedBindingId())) throw new BusinessException(BIK_BINDING_CONFLICT);
            boolean regular = change.changeKind().equals("REPLACE");
            if (regular) {
                for (var slot : slots) {
                    if (slot.keyState().equals("PREVIOUS")) {
                        var expiry =
                                Objects.requireNonNull(slot.expiresAt()).withOffsetSameInstant(ZoneOffset.ofHours(9));
                        throw new BusinessException(
                                BIK_PREVIOUS_KEY_ACTIVE, "직전 키 만료 시각 " + expiry + " 이후에 교체할 수 있습니다.");
                    }
                }
            }
            // 자기 자전거의 만료와 새 연결은 최종 사본 한 건으로 합친다.
            for (var owner : owners) {
                if (bindings.expire(owner.bikeId(), now) && !owner.equals(bike)) changes.changed(owner.bikeNo(), now);
            }
            bindings.requireAvailable(change, bike.bikeId());
            if (!configured) throw new BusinessException(BIK_SETUP_FAILED);
            if (regular) bindings.moveToPrevious(bike.bikeId(), now);
            else if (current != null) bindings.retireCurrent(bike.bikeId(), change.changeKind(), now);
            bindings.insert(
                    change,
                    numbers.nextUuid().toString(),
                    bike.bikeId(),
                    key.actor().id(),
                    now);
            changes.changed(bike.bikeNo(), now);
            OffsetDateTime expiry = regular ? now.plusHours(24) : null;
            return DeviceChanges.ok(new Saved("SAVED", bike.bikeNo(), expiry, expiry));
        });
    }
}
