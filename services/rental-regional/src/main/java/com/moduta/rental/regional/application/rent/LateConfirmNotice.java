package com.moduta.rental.regional.application.rent;

import com.moduta.rental.regional.application.port.NotificationEventPort;
import com.moduta.rental.regional.domain.rental.NoticeSentRepository;
import com.moduta.rental.regional.domain.rental.StartedRental;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 뒤늦게 확정했는데 아직 이용 중인 대여를 이용자에게 알린다(R-RNT-08·12). 대여마다 한 번만 보낸다. */
@Component
@RequiredArgsConstructor
public class LateConfirmNotice {

    private static final String NOTICE_TYPE = "LATE_CONFIRMED";

    private final NoticeSentRepository notices;
    private final NotificationEventPort notifications;

    /** 반납 예정 시각이 지났으면 알려도 notification이 보내지 않으므로 요청하지 않는다. */
    public void request(StartedRental rental, String userId, OffsetDateTime now) {
        if (!rental.dueAt().isAfter(now)) {
            return;
        }
        String causeId = "%s:%s:1".formatted(rental.rentalId(), NOTICE_TYPE);
        if (notices.insertIfAbsent(causeId, NOTICE_TYPE, rental.rentalId(), rental.dueAt()) == 1) {
            notifications.requestLateConfirmed(causeId, userId, rental, now);
        }
    }
}
