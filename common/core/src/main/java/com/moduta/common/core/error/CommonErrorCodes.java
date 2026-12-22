package com.moduta.common.core.error;

import com.moduta.common.core.service.ServiceModule;
import java.util.EnumMap;
import java.util.Map;

/**
 * 공통 오류 상황에 답할 이 서비스의 코드.
 *
 * <p>정하지 않은 상황은 {@code {서비스 코드}_{상황}}({@code BIL_INVALID_REQUEST})으로 답한다. API 명세서의 코드가 이와 다르면 서비스가 빈으로
 * 바꾼다.
 *
 * <pre>{@code
 * @Bean
 * CommonErrorCodes commonErrorCodes() {
 *     return CommonErrorCodes.of(ServiceModule.BILLING, Map.of(
 *             CommonError.INVALID_REQUEST, BillingErrorCode.BIL_INVALID_INPUT));
 * }
 * }</pre>
 */
public final class CommonErrorCodes {

    private final Map<CommonError, ErrorCode> codes = new EnumMap<>(CommonError.class);

    private CommonErrorCodes(ServiceModule module, Map<CommonError, ErrorCode> overrides) {
        for (CommonError error : CommonError.values()) {
            codes.put(
                    error,
                    new FixedErrorCode(
                            module.errorPrefix() + "_" + error.name(), error.getStatus(), error.getMessage(), false));
        }
        codes.putAll(overrides);
    }

    public static CommonErrorCodes of(ServiceModule module) {
        return new CommonErrorCodes(module, Map.of());
    }

    public static CommonErrorCodes of(ServiceModule module, Map<CommonError, ErrorCode> overrides) {
        return new CommonErrorCodes(module, overrides);
    }

    public ErrorCode get(CommonError error) {
        ErrorCode code = codes.get(error);
        if (code == null) {
            throw new IllegalStateException("공통 오류 코드가 없습니다: " + error);
        }
        return code;
    }

    public BusinessException exception(CommonError error) {
        return new BusinessException(get(error));
    }
}
