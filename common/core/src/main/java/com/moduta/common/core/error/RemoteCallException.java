package com.moduta.common.core.error;

import lombok.Getter;
import org.jspecify.annotations.Nullable;

/**
 * 다른 서비스를 불렀는데 정상 응답을 받지 못했다.
 *
 * <p>상대의 업무 거절인지, 결과를 모르는 것인지는 상대의 API 명세서에 따라 부른 쪽 어댑터가 가른다. 잡지 않으면 503으로 답한다.
 */
@Getter
public class RemoteCallException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** 부른 상대({@code payment}, {@code rental-central}) */
    private final String target;

    /** 상대가 답한 HTTP 상태. 응답이 없었으면 null이다. */
    private final @Nullable Integer status;

    /** 상대가 답한 오류 코드. 응답이 없었거나 공통 응답 형식이 아니면 null이다. */
    private final @Nullable String code;

    private RemoteCallException(
            String target, @Nullable Integer status, @Nullable String code, String message, @Nullable Throwable cause) {
        super(message, cause);
        this.target = target;
        this.status = status;
        this.code = code;
    }

    public static RemoteCallException noResponse(String target, Throwable cause) {
        return new RemoteCallException(target, null, null, target + "가 응답하지 않았습니다", cause);
    }

    public static RemoteCallException error(String target, int status, @Nullable String code) {
        return new RemoteCallException(target, status, code, "%s가 %d %s로 답했습니다".formatted(target, status, code), null);
    }

    /** 응답이 없었는지. 상대가 처리했을 수 있으니 같은 번호로 다시 확인한다(공통 API·DB 규격 3.2의 6번). */
    public boolean isNoResponse() {
        return status == null;
    }

    public boolean hasCode(String expected) {
        return expected.equals(code);
    }
}
