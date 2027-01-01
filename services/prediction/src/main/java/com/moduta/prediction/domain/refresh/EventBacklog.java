package com.moduta.prediction.domain.refresh;

/** 입력을 모으는 시각까지 보낸 재고·이용 이벤트를 다 처리했는지(D-PRD-43). */
public record EventBacklog(State stock, State usage) {

    /** 한 종류의 이벤트를 어디까지 처리했는지 */
    public enum State {
        /** 입력을 모으는 시각까지 보낸 것을 다 처리했다 */
        DONE,
        /** 마지막 30초(안)에 보낸 것만 남았다. 밀린 것으로 보지 않는다 */
        RECENT_LEFT,
        /** 밀렸거나, 재시도 토픽에 남았거나, 소비 위치를 확인하지 못했다 */
        LAGGED
    }

    public boolean isDone() {
        return stock == State.DONE && usage == State.DONE;
    }

    public boolean isStockLagged() {
        return stock == State.LAGGED;
    }

    public boolean isUsageLagged() {
        return usage == State.LAGGED;
    }
}
