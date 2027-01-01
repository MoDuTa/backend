package com.moduta.prediction.application.port;

import com.moduta.prediction.domain.refresh.EventBacklog;
import java.time.OffsetDateTime;

/** 재고·이용 이벤트의 소비 위치(D-PRD-27·43). */
public interface EventBacklogPort {

    /**
     * 지금까지 처리한 위치를 한 번 본다. 확인하지 못해도 오류를 던지지 않고 밀린 것으로 답한다.
     *
     * @param snapshotAt 입력을 모으는 시각. 이 시각 전에 보낸 이벤트를 본다
     * @param limit 이 시각 전에 보낸 이벤트가 남았으면 밀린 것이다
     */
    EventBacklog check(OffsetDateTime snapshotAt, OffsetDateTime limit);
}
