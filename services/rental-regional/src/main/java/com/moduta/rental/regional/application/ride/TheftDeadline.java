package com.moduta.rental.regional.application.ride;

import com.moduta.rental.regional.domain.copy.PolicyCopyRepository;
import com.moduta.rental.regional.domain.copy.PolicyVersion;
import com.moduta.rental.regional.domain.rental.FeeItems;
import com.moduta.rental.regional.domain.rental.Rental;
import java.time.OffsetDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 도난 전환 예정 시각. 전환, 임시잠금 해제, 조회와 알림이 같은 값을 써야 풀지도 끝내지도 못하는 대여가 생기지 않는다. */
@Component
@RequiredArgsConstructor
class TheftDeadline {

    private final PolicyCopyRepository policies;

    /** 고정한 요금 항목이 없으면 지금 정책의 도난 기준을 쓴다. 그 값도 없으면 전환하지 않으므로 비어 있다(D-RNT-237). */
    Optional<OffsetDateTime> find(Rental rental, OffsetDateTime now) {
        @Nullable FeeItems items = rental.feeItems();
        if (items != null) {
            return Optional.of(items.theftConvertAt(rental.dueAt()));
        }
        return findCurrentHours(now).map(hours -> rental.dueAt().plusHours(hours));
    }

    /** 지금 시행 중인 정책의 도난 기준(시간) */
    Optional<Integer> findCurrentHours(OffsetDateTime now) {
        return policies.findCurrent(now).map(PolicyVersion::theftHours);
    }
}
