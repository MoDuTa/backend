package com.moduta.prediction.domain.refresh;

/** 호출 때문에 보낼 운영 경보의 종류(D-PRD-36). 회차를 닫을 때 종류마다 한 건으로 모은다. */
public enum CallAlert {
    STOPPED,
    RECOVERED,
    FIRST_FAILED
}
