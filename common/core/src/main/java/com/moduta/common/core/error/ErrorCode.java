package com.moduta.common.core.error;

/**
 * API가 답하는 오류 코드. 서비스마다 열거형 하나가 구현하고, 값은 그 서비스 API 명세서 6장의 코드 그대로다.
 *
 * <pre>{@code
 * @Getter
 * @RequiredArgsConstructor
 * public enum BillingErrorCode implements ErrorCode {
 *     BIL_CASE_CLOSED(409, "이미 처리가 끝난 건입니다.");
 *
 *     private final int status;
 *     private final String message;
 * }
 * }</pre>
 */
public interface ErrorCode {

    /** 응답의 {@code code}. 열거형이면 상수 이름이 그대로 쓰인다. */
    String name();

    /** HTTP 상태 코드(공통 API·DB 규격 6장) */
    int getStatus();

    /** 화면에 보여도 되는 안내. 서비스 안쪽의 오류 내용을 넣지 않는다. */
    String getMessage();

    /**
     * 같은 요청이 다시 와도 답이 바뀌지 않는 최종 거절인지. 최종 거절만 멱등 키에 고정한다.
     *
     * <p>'지금은 안 되니 나중에 다시'인 거절을 true로 두면 상황이 풀린 뒤에도 같은 키로는 계속 거절된다(공통 API·DB 규격 3.2의 4번).
     */
    default boolean isFinal() {
        return false;
    }
}
