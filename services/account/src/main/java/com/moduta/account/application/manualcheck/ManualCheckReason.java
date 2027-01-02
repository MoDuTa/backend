package com.moduta.account.application.manualcheck;

import static com.moduta.account.domain.AccountError.ACC_INVALID_REQUEST;

import java.text.Normalizer;
import java.util.regex.Pattern;

/** F-ACC-31 수동 확인 건 조회·배정. 메모 저장과 EV-ACC-06 발행 전에 같은 기준을 적용한다. */
public final class ManualCheckReason {
    private ManualCheckReason() {}

    // 경보 참조 UUID의 숫자 구간을 연락처로 오인하지 않는다.
    private static final Pattern REFERENCE =
            Pattern.compile("(?i)\\b[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}\\b");
    // 코드 앞의 표기만 제외한다. 코드와 나머지 문구는 그대로 검사한다.
    private static final Pattern ALERT_LABEL = Pattern.compile(
            "(?U)\\b경보\\h*이름[은는이가]?(?:\\h*[:=]\\h*|\\h+)(?=(?:BIL|ACC)_[A-Z][A-Z0-9]*(?:_[A-Z0-9]+)*\\b)");
    private static final Pattern NAME_FIELD = Pattern.compile("(?U)(?:성명|이름)[은는이가]?\\h+\\p{L}{2,}\\b");
    // 구분 기호 없이 표지 뒤에 입력한 인증값도 감사 기록에 담지 않는다.
    private static final Pattern CREDENTIAL = Pattern.compile("(?i)(?:비밀번호|토큰|증표|password|token)[은는이가]?\\h+[!-~]{8,}");
    private static final Pattern PHONE =
            Pattern.compile("(?<!\\d)(?:0|\\+82-?)(?:2|1[016789]|[3-6][1-5]|70|50[2-8]?)-?\\d{3,4}-?\\d{4}(?!\\d)");
    private static final Pattern PRIVATE = Pattern.compile("(?i)(?<!\\d)\\d{6}-?[1-8]\\d{6}(?!\\d)"
            + "|(?:생년월일|생일|출생일|birthdate|dob)[은는이가]?[:=]?\\d"
            + "|(?:성명|이름|비밀번호|토큰|증표|password|token)[은는이가]?[:=]|bearer[\\w.-]{8,}");

    public static String validate(String value) {
        String text = value.strip();
        if (!text.matches("[^\\p{Cntrl}]{5,200}")) throw ACC_INVALID_REQUEST.failure();
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC).replaceAll("[\\p{Cf}]", "");
        String labeled = ALERT_LABEL.matcher(normalized).replaceAll("#");
        String spaced = REFERENCE
                .matcher(labeled)
                .replaceAll("#")
                .replaceAll("[()]", "")
                .replaceAll("[.\\p{Pd}]", "-");
        // 공백을 없애면 뒷말의 숫자가 전화번호 끝에 붙을 수 있어 구분한 형태도 검사한다.
        String scan = spaced.replaceAll("[\\s\\p{Z}]", "");
        if (CREDENTIAL.matcher(normalized).find()
                || NAME_FIELD.matcher(spaced).find()
                || PHONE.matcher(spaced.replaceAll("[\\s\\p{Z}]+", "-")).find()
                || PHONE.matcher(scan).find()
                || PRIVATE.matcher(scan).find()
                || normalized.matches(".*\\S+@\\S+\\.\\S+.*")) throw ACC_INVALID_REQUEST.failure();
        return text;
    }
}
