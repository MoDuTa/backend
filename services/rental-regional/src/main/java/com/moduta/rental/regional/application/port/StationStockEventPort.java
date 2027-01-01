package com.moduta.rental.regional.application.port;

import com.moduta.rental.regional.domain.station.StationStock;
import java.time.OffsetDateTime;

/** EV-RNT-05 대여소별 재고 변경 */
public interface StationStockEventPort {

    void publishChanged(StationStock stock);

    /** 바뀌지 않은 재고를 같은 차수로 다시 보낸다. 이벤트 번호는 새로 만든다(D-RNT-155). */
    void publishAgain(StationStock stock, OffsetDateTime now);
}
