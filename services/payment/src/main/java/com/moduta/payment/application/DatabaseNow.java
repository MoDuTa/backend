package com.moduta.payment.application;

import com.moduta.common.persistence.DatabaseTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 지금의 DB 시각. 저장한 값과 비교할 수 있게 컬럼과 같은 마이크로초까지만 둔다. */
@Component
@RequiredArgsConstructor
public class DatabaseNow {

    private final DatabaseTime databaseTime;

    public OffsetDateTime get() {
        return databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }
}
