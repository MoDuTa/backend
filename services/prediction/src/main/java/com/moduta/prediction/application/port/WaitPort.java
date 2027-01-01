package com.moduta.prediction.application.port;

import java.time.OffsetDateTime;

/** 정한 시각까지 기다린다. 기다리는 동안 트랜잭션과 연결을 잡지 않는다. */
@FunctionalInterface
public interface WaitPort {

    /**
     * DB 시각으로 {@code time}이 될 때까지 기다린다. 이미 지났으면 바로 돌아온다.
     *
     * @throws IllegalStateException 서버가 꺼지면서 기다리기를 멈췄을 때
     */
    void until(OffsetDateTime time);
}
