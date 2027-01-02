package com.moduta.prediction.infra;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.prediction.application.port.WaitPort;
import java.time.Duration;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** DB 시각과의 차이만큼 잔다. pod의 시계가 어긋나도 정한 시각보다 먼저 돌아오지 않는다. */
@Component
@RequiredArgsConstructor
class DatabaseClockWait implements WaitPort {

    private final DatabaseTime databaseTime;

    @Override
    public void until(OffsetDateTime time) {
        Duration left = left(time);
        while (left.isPositive()) {
            try {
                Thread.sleep(left);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("기다리던 중에 서버가 꺼집니다", e);
            }
            left = left(time);
        }
    }

    private Duration left(OffsetDateTime time) {
        return Duration.between(databaseTime.now(), time.toInstant());
    }
}
