package com.moduta.mileage.application.migration;

import static com.moduta.mileage.domain.MileageErrorCode.MIL_FORBIDDEN;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_IDEMPOTENCY_KEY_MISMATCH;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_MIGRATION_INPUT_INVALID;

import com.moduta.common.core.error.BusinessException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** F-MIL-13 이관 저장·정정 입력 검증, V1 환산(D-MIL-27·46) 및 SHA-256 내용 해시 도우미. */
final class MigrationValidationSupport {

    static final String CONVERSION_RULE_V1 = "V1";
    static final String UNIT_POINT = "POINT";

    private static final Pattern TENANT_PATTERN = Pattern.compile("^[0-9]{3}$");
    private static final Pattern CODE_PATTERN = Pattern.compile("^[A-Z0-9_]{1,40}$");
    private static final BigDecimal MAX_POINTS = BigDecimal.valueOf(Integer.MAX_VALUE);

    private MigrationValidationSupport() {}

    static String requireTenantHeaderMatches(@Nullable String headerTenantId, @Nullable String bodyTenantId) {
        if (bodyTenantId == null || !TENANT_PATTERN.matcher(bodyTenantId).matches()) {
            throw new BusinessException(MIL_MIGRATION_INPUT_INVALID, "지자체 번호 형식이 올바르지 않습니다.");
        }
        if (headerTenantId == null || !headerTenantId.equals(bodyTenantId)) {
            throw new BusinessException(MIL_FORBIDDEN, "호출 지역과 요청 지자체 번호가 일치하지 않습니다.");
        }
        return bodyTenantId;
    }

    static void requireIdempotencyKeyMatches(@Nullable String idempotencyKey, String requestId) {
        if (idempotencyKey == null || !idempotencyKey.equals(requestId)) {
            throw new BusinessException(MIL_IDEMPOTENCY_KEY_MISMATCH);
        }
    }

    static String requireNonBlank(@Nullable String value, int maxLen, String fieldName) {
        if (value == null || value.isBlank() || value.length() > maxLen) {
            throw new BusinessException(MIL_MIGRATION_INPUT_INVALID, fieldName + " 형식이 올바르지 않습니다.");
        }
        return value;
    }

    static String requireCode(@Nullable String value, String fieldName) {
        if (value == null || !CODE_PATTERN.matcher(value).matches()) {
            throw new BusinessException(MIL_MIGRATION_INPUT_INVALID, fieldName + " 형식이 올바르지 않습니다.");
        }
        return value;
    }

    static String normalizeWalletSeq(@Nullable String raw) {
        if (raw == null) {
            return "";
        }
        // API-MIL-12: 없으면 null이나 생략, 빈 문자열은 받지 않음
        if (raw.isEmpty() || raw.length() > 40) {
            throw new BusinessException(MIL_MIGRATION_INPUT_INVALID, "walletSeq 형식이 올바르지 않습니다.");
        }
        return raw;
    }

    static String requireSupportedUnit(@Nullable String walletUnit) {
        // D-MIL-46: 환산 기준표 V1은 대문자 POINT 하나만 지원
        if (!UNIT_POINT.equals(walletUnit)) {
            throw new BusinessException(MIL_MIGRATION_INPUT_INVALID, "지원하지 않는 포인트 단위입니다.");
        }
        return UNIT_POINT;
    }

    static BigDecimal parseAmount(@Nullable String raw, String fieldName) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(MIL_MIGRATION_INPUT_INVALID, fieldName + "이(가) 필요합니다.");
        }
        BigDecimal parsed;
        try {
            parsed = new BigDecimal(raw);
        } catch (NumberFormatException e) {
            throw new BusinessException(MIL_MIGRATION_INPUT_INVALID, fieldName + " 형식이 올바르지 않습니다.");
        }
        if (parsed.signum() < 0 || parsed.scale() > 4) {
            throw new BusinessException(MIL_MIGRATION_INPUT_INVALID, fieldName + "은(는) 0 이상 소수 4자리 이하이어야 합니다.");
        }
        if (parsed.signum() == 0) {
            return BigDecimal.ZERO;
        }
        long integerDigits = (long) parsed.precision() - parsed.scale();
        if (integerDigits > 10L) {
            throw new BusinessException(MIL_MIGRATION_INPUT_INVALID, fieldName + "이(가) 허용 범위를 넘습니다.");
        }
        BigDecimal truncated = parsed.setScale(0, RoundingMode.DOWN);
        if (truncated.compareTo(MAX_POINTS) > 0) {
            throw new BusinessException(MIL_MIGRATION_INPUT_INVALID, fieldName + "이(가) 허용 범위를 넘습니다.");
        }
        return parsed;
    }

    static int convertV1ToPoints(BigDecimal amount) {
        // D-MIL-27: 1점 = 1P, 1P 미만 버림
        return amount.setScale(0, RoundingMode.DOWN).intValueExact();
    }

    static String formatAmount(BigDecimal amount) {
        BigDecimal stripped = amount.stripTrailingZeros();
        if (stripped.scale() < 0) {
            stripped = stripped.setScale(0, RoundingMode.UNNECESSARY);
        }
        return stripped.toPlainString();
    }

    static String sha256(@Nullable String... parts) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (@Nullable String part : parts) {
                String safe = part == null ? "<NULL>" : part;
                digest.update(safe.getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0x1F);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 알고리즘을 찾을 수 없습니다.", e);
        }
    }
}
