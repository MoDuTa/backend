package com.moduta.billing.domain.arrears;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 미납 결제 요청에 담은 미납 하나와 그때의 금액. */
@Getter
@Entity
@IdClass(ArrearsPaymentItemId.class)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ArrearsPaymentItem {
    @Id
    private String requestId;

    @Id
    private String arrearsId;

    /** 요청 안의 순서(1부터). payment에 주는 순서다 */
    private int itemSeq;

    private int amount;
}
