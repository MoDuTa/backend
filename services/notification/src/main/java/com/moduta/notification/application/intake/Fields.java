package com.moduta.notification.application.intake;

import com.moduta.common.event.consume.UnreadableEventException;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.*;
import tools.jackson.databind.JsonNode;

/** F-NTF-03 알림 저장 및 전송, F-NTF-04 계정 이벤트에 따른 푸시 등록 정리. 잘못된 값 원문은 로그에 남기지 않는다. */
record Fields(JsonNode json) {
    static void require(boolean valid, String field) {
        if (!valid) throw new UnreadableEventException("알림 필수값 또는 범위 오류: " + field);
    }

    boolean has(String name) {
        return json.hasNonNull(name);
    }

    String text(String name) {
        JsonNode node = json.path(name);
        require(
                node.isString()
                        && !node.asString().isBlank()
                        && !node.asString().contains("\u0000"),
                name);
        return node.asString();
    }

    String id(String name) {
        String value = text(name);
        require(value.length() <= 40 && value.matches("[A-Za-z0-9_-]+"), name);
        return value;
    }

    String one(String name, String... values) {
        String value = text(name);
        require(List.of(values).contains(value), name);
        return value;
    }

    long number(String name) {
        var node = json.path(name);
        require(
                node.isIntegralNumber()
                        && node.canConvertToLong()
                        && node.asLong() >= 0
                        && node.asLong() <= 9007199254740991L,
                name);
        return node.asLong();
    }

    boolean flag(String name) {
        var node = json.path(name);
        require(node.isBoolean(), name);
        return node.asBoolean();
    }

    OffsetDateTime time(String name) {
        try {
            return OffsetDateTime.parse(text(name));
        } catch (DateTimeParseException e) {
            throw new UnreadableEventException("알림 시각 오류: " + name);
        }
    }

    Set<String> roles() {
        var array = json.path("targetRoles");
        require(array.isArray() && !array.isEmpty(), "targetRoles");
        Set<String> roles = new TreeSet<>();
        for (var role : array) require(role.isString() && roles.add(role.asString()), "targetRoles");
        return roles;
    }

    void absent(String... names) {
        for (String name : names) require(!has(name), name);
    }
}
