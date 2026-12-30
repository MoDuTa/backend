package com.moduta.rental.regional.application.device;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * 서명 대상을 푼 JSON 객체. 항목이 없거나 계약과 다르면 {@link IllegalArgumentException}을 던진다.
 *
 * <p>단말은 값이 없는 항목도 null로 적는다(API 명세서 1.3). 항목 자체가 빠졌으면 값이 없는 것이 아니라 잘못 만든 메시지다.
 */
record SignedFields(JsonNode node) {

    private static final Pattern BASE64 = Pattern.compile("[0-9A-Za-z+/]+={0,2}");

    SignedFields {
        if (!node.isObject()) {
            throw new IllegalArgumentException("JSON 객체가 아닙니다");
        }
    }

    long number(String name, long min, long max) {
        return number(name, node.path(name), min, max);
    }

    List<Long> numbers(String name, long min, long max) {
        return array(name)
                .valueStream()
                .map(value -> number(name, value, min, max))
                .toList();
    }

    BigDecimal decimal(String name, long min, long max) {
        JsonNode value = node.path(name);
        if (value.isNumber()) {
            BigDecimal number = value.decimalValue();
            if (number.compareTo(BigDecimal.valueOf(min)) >= 0 && number.compareTo(BigDecimal.valueOf(max)) <= 0) {
                return number;
            }
        }
        throw invalid(name);
    }

    boolean flag(String name) {
        JsonNode value = node.path(name);
        if (!value.isBoolean()) {
            throw invalid(name);
        }
        return value.booleanValue();
    }

    String text(String name, Pattern format) {
        @Nullable String value = textOrNull(name, format);
        if (value == null) {
            throw invalid(name);
        }
        return value;
    }

    @Nullable
    String textOrNull(String name, Pattern format) {
        JsonNode value = node.path(name);
        if (value.isNull()) {
            return null;
        }
        if (!value.isString() || !format.matcher(value.stringValue()).matches()) {
            throw invalid(name);
        }
        return value.stringValue();
    }

    /** 상황에 따라 항목 자체가 없을 수 있는 값. 없으면 null이다. */
    @Nullable
    String optionalText(String name, Pattern format) {
        return isAbsent(name) ? null : textOrNull(name, format);
    }

    /** 항목이 없거나 값이 null인지 */
    boolean isAbsent(String name) {
        return node.path(name).isMissingNode() || node.path(name).isNull();
    }

    /** 길이가 맞는 Base64인지 본다. */
    void requireBase64(String name, int minBytes, int maxBytes) {
        int length = Base64.getDecoder().decode(text(name, BASE64)).length;
        if (length < minBytes || length > maxBytes) {
            throw invalid(name);
        }
    }

    /** 원문을 DB에 담을 수 있는지 본다. {@code jsonb}는 NUL과 짝이 없는 서로게이트를 받지 않는다. 모르는 항목도 그대로 저장하므로 전체를 본다. */
    void requireStorable() {
        if (!isStorable(node)) {
            throw new IllegalArgumentException("저장할 수 없는 문자가 있습니다");
        }
    }

    SignedFields object(String name) {
        JsonNode value = node.path(name);
        if (!value.isObject()) {
            throw invalid(name);
        }
        return new SignedFields(value);
    }

    @Nullable
    SignedFields objectOrNull(String name) {
        return node.path(name).isNull() ? null : object(name);
    }

    List<SignedFields> objects(String name) {
        return array(name).valueStream().map(SignedFields::new).toList();
    }

    private static boolean isStorable(JsonNode value) {
        return (!value.isString() || isStorable(value.stringValue()))
                && value.propertyNames().stream().allMatch(SignedFields::isStorable)
                && value.valueStream().allMatch(SignedFields::isStorable);
    }

    private static boolean isStorable(String text) {
        return text.indexOf('\0') < 0 && StandardCharsets.UTF_8.newEncoder().canEncode(text);
    }

    private JsonNode array(String name) {
        JsonNode value = node.path(name);
        if (!value.isArray()) {
            throw invalid(name);
        }
        return value;
    }

    private static long number(String name, JsonNode value, long min, long max) {
        if (!value.isIntegralNumber()
                || !value.canConvertToLong()
                || value.longValue() < min
                || value.longValue() > max) {
            throw invalid(name);
        }
        return value.longValue();
    }

    private static IllegalArgumentException invalid(String name) {
        return new IllegalArgumentException("값이 계약과 다릅니다: " + name);
    }
}
