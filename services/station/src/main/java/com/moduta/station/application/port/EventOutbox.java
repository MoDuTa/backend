package com.moduta.station.application.port;

import java.time.Instant;

/** F-STN-02·03·12 업무 변경과 같은 트랜잭션에서 발행할 이벤트를 기록한다. */
public interface EventOutbox {
    void append(String eventType, String topic, String key, Object payload, Instant occurredAt);
}
