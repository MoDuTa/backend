package com.moduta.rental.regional.application.field;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.port.LongUnrecoveredEventPort;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.bike.LongResend;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-RNT-24 현장 작업 반영(장기 미회수 변경 다시 보내기). 장기 미회수 Y를 같은 변경 차수로 3일(안) 동안 다시 보낸다(기능명세서 0.6).
 *
 * <p>다시 보낼 시각을 조건에 넣어 옮긴 pod만 보낸다. 자전거마다 트랜잭션을 나눠 한 대가 실패해도 나머지는 보낸다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ResendLongUnrecovered {

    private final BikeUsageRepository usages;
    private final LongUnrecoveredEventPort events;
    private final TransactionTemplate transaction;
    private final DatabaseTime databaseTime;

    /** 보내지 못한 자전거가 있으면 나머지를 모두 보낸 뒤 던진다. 주기 작업 지표에 실패로 남는다. */
    public void execute() {
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        RuntimeException failure = null;
        for (LongResend due : usages.findDueLongResends(now)) {
            try {
                transaction.executeWithoutResult(status -> resend(due, now));
            } catch (RuntimeException e) {
                log.error(
                        "장기 미회수 변경을 다시 보내지 못했습니다. 다음 회차에 다시 합니다: {}",
                        due.change().bikeNo(),
                        e);
                failure = failure == null ? e : failure;
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    private void resend(LongResend due, OffsetDateTime now) {
        if (usages.moveLongResendIfUnchanged(due, due.nextAfter(now)) == 1) {
            events.publishChanged(due.change(), now);
        }
    }
}
