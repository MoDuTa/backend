package com.moduta.rental.regional.infra.client.central;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.rental.regional.application.port.CentralSlotPort;
import com.moduta.rental.regional.domain.rent.SlotAnswer;
import com.moduta.rental.regional.domain.rent.SlotHolder;
import com.moduta.rental.regional.domain.rent.SlotRejection;
import com.moduta.rental.regional.domain.rent.SlotState;
import com.moduta.rental.regional.infra.client.central.dto.OccupationClientRequest;
import com.moduta.rental.regional.infra.client.central.dto.OccupationClientResponse;
import com.moduta.rental.regional.infra.client.central.dto.RecoveryClientRequest;
import com.moduta.rental.regional.infra.client.central.dto.ReoccupationClientRequest;
import com.moduta.rental.regional.infra.client.central.dto.SlotClientResponse;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 중앙 rental의 이용자 선점 자리(API-RNT-47~50). */
@Component
@RequiredArgsConstructor
class CentralRentalClientAdapter implements CentralSlotPort {

    private final CentralRentalClient client;
    private final CentralOccupationClient occupations;
    private final DeploymentNames names;

    @Override
    public SlotState getSlot(String userId) {
        SlotClientResponse data = client.getSlot(userId).data();
        @Nullable SlotHolder occupant = toHolder(data.getOccupant());
        SlotClientResponse.@Nullable PendingFee fee = data.getPendingFee();
        @Nullable SlotHolder pendingFee = fee == null ? null : toHolder(fee.getTenantId(), fee.getRentalId());
        @Nullable String status = data.getSlotStatus();
        boolean isKnown = switch (status) {
            case "EMPTY", "WITHDRAW_LOCKED" -> occupant == null;
            case "OCCUPIED" -> occupant != null;
            case null, default -> false;
        };
        if (!userId.equals(data.getUserId()) || !isKnown) {
            throw new IllegalArgumentException("이용자 선점 자리의 값이 계약과 다릅니다: " + status);
        }
        return new SlotState("WITHDRAW_LOCKED".equals(status), occupant, pendingFee);
    }

    @Override
    public SlotAnswer occupy(String userId, String rentRequestId) {
        OccupationClientRequest request = OccupationClientRequest.builder()
                .tenantId(tenantId())
                .rentRequestId(rentRequestId)
                .build();
        return toAnswer(occupations.occupy(userId, rentRequestId, request).data());
    }

    @Override
    public SlotAnswer reoccupy(String userId, String rentRequestId, int slotSeq) {
        ReoccupationClientRequest request = ReoccupationClientRequest.builder()
                .tenantId(tenantId())
                .rentRequestId(rentRequestId)
                .slotSeq(slotSeq)
                .build();
        return toAnswer(
                client.reoccupy(userId, rentRequestId + ":" + slotSeq, request).data());
    }

    @Override
    public void requestRecovery(String userId, BlockReason reason, SlotHolder blocker) {
        client.requestRecovery(RecoveryClientRequest.builder()
                .userId(userId)
                .blockReason(reason.name())
                .originTenantId(blocker.tenantId())
                .rentRequestId(blocker.number())
                .build());
    }

    private static SlotAnswer toAnswer(OccupationClientResponse data) {
        if ("TAKEN".equals(data.getResult())) {
            return SlotAnswer.TAKEN;
        }
        @Nullable String code = data.getRejectCode();
        if (!"REJECTED".equals(data.getResult()) || code == null) {
            throw new IllegalArgumentException("자리 잡기의 답이 계약과 다릅니다: " + data.getResult());
        }
        return new SlotAnswer(SlotRejection.valueOf(code), toHolder(data.getOccupant()));
    }

    private static @Nullable SlotHolder toHolder(SlotClientResponse.@Nullable Occupant occupant) {
        return occupant == null ? null : toHolder(occupant.getTenantId(), occupant.getRentRequestId());
    }

    private static SlotHolder toHolder(@Nullable String tenantId, @Nullable String number) {
        if (tenantId == null || number == null || !number.startsWith(tenantId + "-")) {
            throw new IllegalArgumentException("자리를 가진 번호가 계약과 다릅니다: " + number);
        }
        return new SlotHolder(tenantId, number);
    }

    private String tenantId() {
        return names.tenantId().orElseThrow().value();
    }
}
