package com.moduta.common.persistence.idempotency;

import org.jspecify.annotations.Nullable;

/**
 * 멱등 키로 처리한 결과. 컨트롤러가 상태 코드와 본문을 그대로 답한다.
 *
 * @param status HTTP 상태 코드
 * @param body 응답 본문. 저장해 둔 결과를 다시 줄 때는 JSON 트리다
 * @param isConfirmed 확정된 결과인지. 확정된 것만 키에 고정한다
 */
public record IdempotentResponse(int status, @Nullable Object body, boolean isConfirmed) {

    public IdempotentResponse {
        if (isConfirmed && (status < 200 || status >= 300)) {
            throw new IllegalArgumentException("확정된 결과는 2xx만 됩니다. 거절은 BusinessException으로 던지세요: " + status);
        }
    }

    /** 확정된 결과. 같은 키로 다시 오면 이 응답을 그대로 준다. 최종 거절은 여기에 담지 않고 예외로 던진다. */
    public static IdempotentResponse confirmed(int status, @Nullable Object body) {
        return new IdempotentResponse(status, body, true);
    }

    /** '처리 중'이나 '보류'처럼 바뀔 수 있는 결과. 키와 요청 해시만 남기고, 같은 키와 같은 요청으로 다시 오면 그때의 상태로 다시 판정한다. */
    public static IdempotentResponse temporary(int status, @Nullable Object body) {
        return new IdempotentResponse(status, body, false);
    }
}
