package com.moduta.settlement.application.port;

/** payment가 답하지 않았거나 쓸 수 없는 답을 했다. 그 지자체만 잠시 뒤 다시 부른다(F-SET-03 E1). */
public class PaymentUnansweredException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public PaymentUnansweredException(String message, Throwable cause) {
        super(message, cause);
    }
}
