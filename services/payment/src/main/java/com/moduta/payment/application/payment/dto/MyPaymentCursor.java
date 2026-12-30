package com.moduta.payment.application.payment.dto;

import com.moduta.payment.domain.PagePosition;
import com.moduta.payment.domain.QueryPeriod;
import java.util.Objects;

/**
 * 내 결제·환불 내역의 다음 쪽을 이을 자리.
 *
 * @param period 처음 요청에서 정한 기간. 날짜를 넣지 않은 목록을 자정이 지난 뒤 이어 받아도 첫날의 결제가 빠지지 않게 이 기간을 그대로 읽는다
 * @param position 앞 쪽 마지막 줄의 자리
 */
public record MyPaymentCursor(QueryPeriod period, PagePosition position) {

    /** 서버가 준 커서가 아니면 만들지 못하게 한다. */
    public MyPaymentCursor {
        Objects.requireNonNull(period);
        Objects.requireNonNull(position);
    }
}
