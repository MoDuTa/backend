package com.moduta.billing.application.charge;

import com.moduta.billing.application.charge.dto.ChargeStatus;
import com.moduta.billing.application.charge.dto.FindRentalChargesQuery;
import com.moduta.billing.application.charge.dto.RentalChargeResult;
import com.moduta.billing.domain.arrears.Arrears;
import com.moduta.billing.domain.charge.ChargedRental;
import com.moduta.billing.domain.charge.RentalCharge;
import com.moduta.billing.domain.charge.RentalChargeRepository;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-BIL-07 대여별 청구 상태 조회. 요금이 확정된 대여의 상태를 준다.
 *
 * <p>범위 밖의 대여와 아직 확정되지 않은 대여는 똑같이 결과에서 빠져 있는지 없는지가 드러나지 않는다(E1).
 */
@Service
@RequiredArgsConstructor
public class FindRentalCharges {

    private final RentalChargeRepository charges;

    @Transactional(readOnly = true)
    public List<RentalChargeResult> execute(FindRentalChargesQuery query) {
        Collection<String> rentalIds = new HashSet<>(query.getRentalIds());
        @Nullable String userId = query.getUserId();
        List<ChargedRental> found = userId != null
                ? charges.findOfUser(userId, rentalIds)
                : charges.findOfTenant(Objects.requireNonNull(query.getTenantId()), rentalIds);
        return found.stream().map(FindRentalCharges::toResult).toList();
    }

    private static RentalChargeResult toResult(ChargedRental rental) {
        RentalCharge charge = rental.charge();
        @Nullable Arrears arrears = rental.arrears();
        return RentalChargeResult.builder()
                .rentalId(charge.getRentalId())
                .userId(charge.getUserId())
                .chargeStatus(ChargeStatus.of(arrears == null ? null : arrears.getStatus()))
                .amount(arrears == null ? charge.getAmount() : arrears.getAmount())
                .arrearsId(arrears == null ? null : arrears.getArrearsId())
                .refundRequestedTotal(arrears == null ? 0 : arrears.getRefundRequestedTotal())
                .refundedTotal(arrears == null ? 0 : arrears.getRefundedTotal())
                .build();
    }
}
