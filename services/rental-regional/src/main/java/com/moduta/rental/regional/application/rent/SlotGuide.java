package com.moduta.rental.regional.application.rent;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.rent.RentRequest;
import com.moduta.rental.regional.domain.rent.RentRequestRepository;
import com.moduta.rental.regional.domain.rent.SlotHolder;
import com.moduta.rental.regional.domain.rental.RentalRepository;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 자리를 차지한 번호를 이 지역의 기록과 대조해 시민에게 안내할 사유를 고른다(R-RNT-01 1번, D-RNT-131·161·219). */
@Component
@RequiredArgsConstructor
class SlotGuide {

    private final RentRequestRepository requests;
    private final RentalRepository rentals;
    private final DeploymentNames names;

    /**
     * 안내할 사유.
     *
     * @param isRecoverable 자리 해제가 유실됐을 수 있어 복구를 맡길지
     */
    record Guide(RentalErrorCode code, boolean isRecoverable) {}

    Guide explain(SlotHolder occupant) {
        if (!occupant.tenantId().equals(names.tenantId().orElseThrow().value())) {
            return new Guide(RentalErrorCode.RNT_SLOT_OCCUPIED_OTHER_TENANT, true);
        }
        Optional<RentRequest> request = requests.find(occupant.number());
        if (request.isPresent() && request.get().isPending() && !request.get().isReleasedByReport()) {
            return new Guide(RentalErrorCode.RNT_SLOT_REQUEST_IN_PROGRESS, false);
        }
        if (rentals.isOpen(occupant.number())) {
            return new Guide(RentalErrorCode.RNT_SLOT_RENTAL_IN_PROGRESS, false);
        }
        return new Guide(RentalErrorCode.RNT_RETURN_PROCESSING, true);
    }
}
