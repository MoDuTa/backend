package com.moduta.rental.regional.application.port;

import java.time.OffsetDateTime;

/** EV-RNT-13 지자체 상태 저장 회신 */
public interface TenantStatusEventPort {

    /**
     * 사본을 저장했다고 답한다.
     *
     * @param savedChangeNo 받은 상태 변경 번호. tenant는 번호가 같은 건만 확인으로 바꾼다
     */
    void publishSaved(long savedChangeNo, OffsetDateTime savedAt);
}
