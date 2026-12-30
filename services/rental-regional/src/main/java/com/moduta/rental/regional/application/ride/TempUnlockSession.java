package com.moduta.rental.regional.application.ride;

import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.copy.PolicyCopyRepository;
import com.moduta.rental.regional.domain.copy.PolicyVersion;
import com.moduta.rental.regional.domain.rental.FeeItems;
import com.moduta.rental.regional.domain.rental.Rental;
import java.time.Duration;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 예비 경로 허가값의 세션 유효 시간(기능명세서 0.5, D-RNT-89·225) */
@Component
@RequiredArgsConstructor
class TempUnlockSession {

    /** 도난으로 전환되지 않는 대여에 적어도 주는 시간. 다시 잠가 반납할 만큼이다. */
    private static final Duration MIN_WITHOUT_CONVERSION = Duration.ofHours(1);

    private final PolicyCopyRepository policies;

    /**
     * 도난 전환 예정 시각까지 남은 시간. 그 뒤에는 도난으로 끝난 대여라 세션 키로 열 수 없어야 한다.
     *
     * <p>도난 보류 중이거나 도난 기준을 알 수 없으면 예정 시각이 지나도 전환되지 않으므로 1시간보다 짧지 않게 준다.
     *
     * @throws BusinessException 도난 전환 예정 시각이 됐을 때. 전환 작업(F-RNT-18)이 아직 돌지 않았어도 끝난 대여로 본다(F-RNT-04 E8)
     */
    Duration validFor(Rental rental, OffsetDateTime now) {
        @Nullable Integer theftHours = findTheftHours(rental, now);
        Duration remaining = Duration.between(now, rental.dueAt().plusHours(theftHours == null ? 0 : theftHours));
        if (rental.isTheftHold() || theftHours == null) {
            return remaining.compareTo(MIN_WITHOUT_CONVERSION) < 0 ? MIN_WITHOUT_CONVERSION : remaining;
        }
        // 단말은 세션 유효 시간을 초 단위로 받는다
        if (remaining.toSeconds() < 1) {
            throw new BusinessException(RentalErrorCode.RNT_RENTAL_ENDED);
        }
        return remaining;
    }

    /** 고정한 요금 항목이 없으면 지금 정책의 도난 기준을 쓴다. */
    private @Nullable Integer findTheftHours(Rental rental, OffsetDateTime now) {
        @Nullable FeeItems items = rental.feeItems();
        return items != null
                ? Integer.valueOf(items.theftHours())
                : policies.findCurrent(now).map(PolicyVersion::theftHours).orElse(null);
    }
}
