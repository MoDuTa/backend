package com.moduta.billing.domain.arrears;

/** 한 결제 요청에 미납 하나는 한 번만 들어간다. */
public record ArrearsPaymentItemId(String requestId, String arrearsId) {}
