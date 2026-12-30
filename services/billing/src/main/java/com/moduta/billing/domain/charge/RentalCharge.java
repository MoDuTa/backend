package com.moduta.billing.domain.charge;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.Set;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 대여 하나의 요금 확정 결과. 가장 최근에 반영한 차수의 값이다. */
@Getter
@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RentalCharge {

    /** 앞 차수가 이 사유로 끝났을 때만 요금을 정정할 수 있다(D-BIL-17). */
    private static final Set<String> CORRECTABLE_END_REASONS =
            Set.of("THEFT_CONVERTED", "THEFT_REPORTED", "ADMIN_RETURN");

    @Id
    private String rentalId;

    private String userId;
    private String tenantId;
    private long appliedRevision;

    /** 최신 확정 요금(원) */
    private int amount;

    /** rental이 준 종료 사유 코드 */
    private String endReason;

    private boolean isNoChargeEnd;

    /** 회원 번호가 비어 온 적이 있는 대여인지(D-BIL-60) */
    private boolean isUserWithdrawn;

    private OffsetDateTime firstAppliedAt;

    /** 처음 받은 확정으로 만든다. 앞 차수가 빠졌어도 금액이 그 차수의 전체라 그대로 쓴다. */
    public static RentalCharge create(
            ChargeRevision first, String userId, boolean isUserWithdrawn, OffsetDateTime firstAppliedAt) {
        RentalCharge charge = new RentalCharge();
        charge.rentalId = first.getRentalId();
        charge.userId = userId;
        charge.tenantId = first.getTenantId();
        charge.appliedRevision = first.getRevision();
        charge.amount = first.getAmount();
        charge.endReason = first.getEndReason();
        charge.isNoChargeEnd = first.isNoChargeEnd();
        charge.isUserWithdrawn = isUserWithdrawn;
        charge.firstAppliedAt = firstAppliedAt;
        return charge;
    }

    /** 이 대여에 반영할 수 없는 정정이면 그 사유(F-BIL-12 1단계, E2). 금액은 같거나 줄어들어야 한다. */
    public Optional<ChargeRejectReason> findRejectReason(ChargeRevisionContent correction) {
        if (!tenantId.equals(correction.tenantId())) {
            return Optional.of(ChargeRejectReason.TENANT_MISMATCH);
        }
        if (!CORRECTABLE_END_REASONS.contains(endReason)) {
            return Optional.of(ChargeRejectReason.NOT_THEFT_CHARGE);
        }
        return correction.amount() > amount ? Optional.of(ChargeRejectReason.AMOUNT_INCREASED) : Optional.empty();
    }
}
