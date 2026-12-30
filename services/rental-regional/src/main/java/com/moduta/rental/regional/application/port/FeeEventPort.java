package com.moduta.rental.regional.application.port;

import com.moduta.rental.regional.domain.rental.FeeConfirmation;

/** 요금 확정·정정 이벤트. */
public interface FeeEventPort {

    /** EV-RNT-02 요금 확정·정정. 다시 보낼 때도 처음과 같은 내용이다. */
    void publishConfirmed(FeeConfirmation fee);
}
