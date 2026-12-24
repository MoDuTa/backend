package com.moduta.rental.regional.application.port;

import com.moduta.rental.regional.domain.station.StationStock;

/** EV-RNT-05 대여소별 재고 변경 */
public interface StationStockEventPort {

    void publishChanged(StationStock stock);
}
