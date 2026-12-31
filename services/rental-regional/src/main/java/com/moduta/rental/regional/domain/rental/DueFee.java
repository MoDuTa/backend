package com.moduta.rental.regional.domain.rental;

import java.time.Duration;
import java.time.OffsetDateTime;

/**
 * billing의 처리 결과가 없어 다시 보낼 때가 된 확정 차수(ERD 3.5).
 *
 * @param nextSendAt 저장돼 있던 다시 보낼 시각
 * @param sendCount 첫 전송과 스케줄 전송을 센 횟수. 막힌 이용자의 재시도는 세지 않는다(D-RNT-232)
 * @param isBlocking 이용자의 새 대여를 막고 있는 대여인지(D-RNT-113)
 */
public record DueFee(String rentalId, int revision, OffsetDateTime nextSendAt, int sendCount, boolean isBlocking) {

    private static final Duration HOURLY = Duration.ofHours(1);
    private static final Duration DAILY = Duration.ofDays(1);

    /** 이번 다음에 보낼 시각. 처음 다시 보낸 뒤에는 1시간, 그 뒤에는 하루다. 새 대여를 막는 요금은 계속 1시간이다. */
    public OffsetDateTime nextAfter(OffsetDateTime now) {
        return now.plus(isBlocking || sendCount == 1 ? HOURLY : DAILY);
    }
}
