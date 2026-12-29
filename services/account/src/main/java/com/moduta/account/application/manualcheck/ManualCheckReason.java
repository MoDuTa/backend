package com.moduta.account.application.manualcheck;

import static com.moduta.account.domain.AccountError.ACC_INVALID_REQUEST;

import java.text.Normalizer;
import java.util.regex.Pattern;

/** F-ACC-31 수동 확인 건 조회·배정. 메모 저장과 EV-ACC-06 발행 전에 같은 기준을 적용한다. */
final class ManualCheckReason {
    private ManualCheckReason() {}

    // 경보 참조 UUID의 숫자 구간을 연락처로 오인하지 않는다.
    private static final Pattern REFERENCE =
            Pattern.compile("(?i)\\b[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}\\b");
    private static final Pattern PHONE =
            Pattern.compile("(?<!\\d)(?:0|\\+82-?)(?:2|1[016789]|[3-6][1-5]|70|50[2-8]?)-?\\d{3,4}-?\\d{4}(?!\\d)");
    private static final Pattern PRIVATE = Pattern.compile("(?i)(?<!\\d)\\d{6}-?[1-8]\\d{6}(?!\\d)"
            + "|(?:생년월일|생일|출생일|birthdate|dob)[:=]?\\d"
            + "|(?:성명|이름|비밀번호|토큰|증표|password|token)[:=]|bearer[\\w.-]{8,}");

    static String validate(String value) {
        String text = value.strip();
        if (!text.matches("[^\\p{Cntrl}]{5,200}")) throw ACC_INVALID_REQUEST.failure();
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC).replaceAll("[\\p{Cf}]", "");
        String scan = REFERENCE
                .matcher(normalized)
                .replaceAll("#")
                .replaceAll("[\\s\\p{Z}()]", "")
                .replaceAll("[.\\p{Pd}]", "-");
        if (PHONE.matcher(scan).find() || PRIVATE.matcher(scan).find() || normalized.matches(".*\\S+@\\S+\\.\\S+.*"))
            throw ACC_INVALID_REQUEST.failure();
        return text;
    }
}
