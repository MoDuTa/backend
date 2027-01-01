package com.moduta.rental.regional.application.bike;

import com.moduta.rental.regional.application.port.BikeRestrictionEventPort;
import com.moduta.rental.regional.domain.bike.UsageRestriction;
import com.moduta.rental.regional.domain.bike.UsageRestrictionRepository;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** bike에 점검이나 단말 확인 필요를 요청한다(R-RNT-14). bike의 반영을 기다리지 않고 바로 대여를 막는다. */
@Component
@RequiredArgsConstructor
public class InspectionRequests {

    /** bike의 반영을 기다리는 시간(기능명세서 0.5, D-RNT-118) */
    private static final Duration RESEND_AFTER = Duration.ofMinutes(10);

    private final UsageRestrictionRepository restrictions;
    private final BikeRestrictionEventPort events;

    /**
     * 점검 지정을 저장하고 요청을 보낸다.
     *
     * @return 지정 순번
     */
    public long request(
            String bikeNo, String reasonType, @Nullable String basisId, OffsetDateTime occurredAt, OffsetDateTime now) {
        UsageRestriction restriction =
                restrictions.set(bikeNo, reasonType, basisId, occurredAt, now, now.plus(RESEND_AFTER));
        events.requestSet(restriction, now);
        return restriction.setSeq();
    }

    /**
     * 통신 이상이나 LTE 이상을 지정하고 요청을 보낸다. 이미 걸려 있으면 아무것도 하지 않는다(ERD 3.14). 자전거를 잠근 뒤에 부른다.
     *
     * @return 지정 순번. 이미 걸려 있으면 비어 있다
     */
    public Optional<Long> requestIfAbsent(String bikeNo, String reasonType, OffsetDateTime now) {
        return restrictions.hasActive(bikeNo, reasonType)
                ? Optional.empty()
                : Optional.of(request(bikeNo, reasonType, null, now, now));
    }
}
