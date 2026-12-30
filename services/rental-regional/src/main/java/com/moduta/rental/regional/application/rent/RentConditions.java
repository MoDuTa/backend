package com.moduta.rental.regional.application.rent;

import com.moduta.common.tenant.AppliedTenantStatus;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.rental.regional.application.bike.LockedBike;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.copy.PolicyCopyRepository;
import com.moduta.rental.regional.domain.copy.PolicyVersion;
import com.moduta.rental.regional.domain.copy.TenantSnapshotRepository;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 대여 자격 3·4·5번(R-RNT-01). 이 지역의 자료로 판정하며 사전 조회와 첫 승인이 함께 쓴다. */
@Component
@RequiredArgsConstructor
class RentConditions {

    private final TenantSnapshotRepository tenants;
    private final PolicyCopyRepository policies;

    /** 3번 자전거. 빌릴 수 있으면 비어 있다. */
    Optional<RentalErrorCode> findBikeBlock(LockedBike bike) {
        if (bike.isRentable()) {
            return Optional.empty();
        }
        boolean isOnlyDeviceCheck = bike.usage().status() == UsageStatus.IDLE && !bike.isInspection();
        return Optional.of(
                isOnlyDeviceCheck ? RentalErrorCode.RNT_BIKE_DEVICE_CHECK : RentalErrorCode.RNT_BIKE_NOT_AVAILABLE);
    }

    /** 앞 대여가 끝나지 않은 것만 문제인지(F-RNT-01 A5). */
    boolean isOnlyInUse(LockedBike bike) {
        UsageStatus status = bike.usage().status();
        return (status == UsageStatus.RIDING || status == UsageStatus.TEMP_LOCKED) && bike.canBeRentedWhenIdle();
    }

    boolean hasTenantCopy() {
        return tenants.find().isPresent();
    }

    /** 4번 지자체의 '대여 시작 가능'. 적용 시각이 지난 예정이 있으면 확정을 받기 전이라도 그 값으로 본다(D-RNT-55). */
    boolean isTenantRentable(OffsetDateTime now) {
        return tenants.find()
                .map(snapshot -> snapshot.copy()
                        .dueReservation(now.toInstant())
                        .map(reservation -> reservation.flags())
                        .orElseGet(() -> {
                            AppliedTenantStatus<Boolean> current =
                                    snapshot.copy().current();
                            return current != null && current.flags();
                        }))
                .orElse(false);
    }

    /** 운영 종료한 지자체인지. 사본이 아직 없으면 아니라고 본다. */
    boolean isTenantEnded(OffsetDateTime now) {
        return tenants.find()
                .map(snapshot -> snapshot.copy()
                        .dueReservation(now.toInstant())
                        .map(reservation -> reservation.targetStatus())
                        .orElseGet(() -> Objects.requireNonNull(snapshot.copy().current())
                                .status()))
                .filter(status -> status == TenantStatus.ENDED)
                .isPresent();
    }

    /** 5번 현재 운영 정책. 도난 기준이 없으면 세션 유효 시간을 정할 수 없어 없는 것으로 본다. */
    Optional<PolicyVersion> findPolicy(OffsetDateTime now) {
        return policies.findCurrent(now).filter(policy -> policy.theftHours() != null);
    }
}
