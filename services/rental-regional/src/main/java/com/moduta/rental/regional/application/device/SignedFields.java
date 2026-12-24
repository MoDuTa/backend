package com.moduta.rental.regional.application.device;

import java.math.BigDecimal;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** 서명 대상을 푼 JSON 객체. 항목이 없거나 계약과 다르면 {@link IllegalArgumentException}을 던진다. */
record SignedFields(JsonNode node) {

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
        if (isAbsent(value)) {
            return null;
        }
        if (!value.isString() || !format.matcher(value.stringValue()).matches()) {
            throw invalid(name);
        }
        return value.stringValue();
    }

    SignedFields object(String name) {
        return new SignedFields(node.path(name));
    }

    @Nullable
    SignedFields objectOrNull(String name) {
        return isAbsent(node.path(name)) ? null : object(name);
    }

    List<SignedFields> objects(String name) {
        return array(name).valueStream().map(SignedFields::new).toList();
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

    private static boolean isAbsent(JsonNode value) {
        return value.isMissingNode() || value.isNull();
    }

    private static IllegalArgumentException invalid(String name) {
        return new IllegalArgumentException("값이 계약과 다릅니다: " + name);
    }
}
