package com.moduta.common.core.error;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.service.ServiceModule;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CommonErrorCodesTest {

    @Test
    @DisplayName("서비스가 정한 코드를 쓰고, 정하지 않은 상황은 서비스 코드를 앞에 붙인다")
    void usesServiceCodeFirst() {
        ErrorCode own = new FixedErrorCode("BIL_INVALID_INPUT", 400, "요청 값을 확인해 주세요", false);
        CommonErrorCodes codes = CommonErrorCodes.of(ServiceModule.BILLING, Map.of(CommonError.INVALID_REQUEST, own));

        assertThat(codes.get(CommonError.INVALID_REQUEST)).isSameAs(own);
        assertThat(codes.get(CommonError.KEY_CONFLICT).name()).isEqualTo("BIL_KEY_CONFLICT");
        assertThat(codes.get(CommonError.KEY_CONFLICT).getStatus()).isEqualTo(409);
    }
}
