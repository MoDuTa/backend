package com.moduta.notification.application.audience;

import com.moduta.common.event.consume.UnreadableEventException;
import java.time.*;
import java.util.*;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** F-NTF-05 공지 게시·열람·삭제 P1. 대상 보유 서비스의 게시 시점 명단(제안). */
public record AudienceBatch(
        String noticeId,
        Instant postedAt,
        String source,
        String scope,
        @Nullable String tenant,
        int number,
        int total,
        List<String> accounts) {
    private static final Pattern ID =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");

    public static AudienceBatch read(JsonNode payload, @Nullable String tenant) {
        String notice = text(payload, "noticeId");
        String source = text(payload, "sourceService");
        String scope = text(payload, "scopeKey");
        String role = text(payload, "role");
        if (!ID.matcher(notice).matches()
                || !(tenant == null ? payload.path("tenantId").isNull() : tenant.equals(text(payload, "tenantId")))
                || !scope.equals(scopeKey(tenant, source, role))) throw invalid();

        int number = count(payload, "batchNo");
        int total = count(payload, "batchTotal");
        var empty = payload.path("empty");
        var ids = payload.path("accountIds");
        if (!empty.isBoolean()
                || !ids.isArray()
                || ids.size() > 500
                || total > 10000
                || (empty.asBoolean()
                        ? number != 0 || total != 0 || !ids.isEmpty()
                        : number < 1 || number > total || ids.isEmpty())) throw invalid();
        var accounts = new TreeSet<String>();
        for (var id : ids) {
            if (!id.isString() || !ID.matcher(id.asString()).matches()) throw invalid();
            accounts.add(id.asString());
        }
        try {
            var postedAt = OffsetDateTime.parse(text(payload, "postedAt")).toInstant();
            return new AudienceBatch(notice, postedAt, source, scope, tenant, number, total, List.copyOf(accounts));
        } catch (DateTimeException invalidTime) {
            throw invalid();
        }
    }

    private static String scopeKey(@Nullable String tenant, String source, String role) {
        if (tenant != null && (!tenant.matches("[0-9]{3}") || tenant.equals("000"))) throw invalid();
        String suffix = switch (source) {
            case "RENTAL" -> {
                if (tenant == null) throw invalid();
                yield "CITIZEN:RIDING";
            }
            case "BILLING" -> "CITIZEN:PASS_HOLDER";
            case "ACCOUNT" -> "DRIVER:AFFILIATED";
            default -> throw invalid();
        };
        if (!suffix.startsWith(role + ":")) throw invalid();
        return (tenant == null ? "ALL" : tenant) + ":" + suffix;
    }

    private static String text(JsonNode payload, String key) {
        var value = payload.path(key);
        if (!value.isString()) throw invalid();
        return value.asString();
    }

    private static int count(JsonNode payload, String key) {
        var value = payload.path(key);
        if (!value.isInt()) throw invalid();
        return value.asInt();
    }

    private static UnreadableEventException invalid() {
        return new UnreadableEventException("중요 공지 대상 묶음의 범위와 형식을 확인해 주세요");
    }
}
