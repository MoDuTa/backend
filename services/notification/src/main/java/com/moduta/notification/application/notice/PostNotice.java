package com.moduta.notification.application.notice;

import static com.moduta.notification.domain.NotificationError.*;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.notification.application.notice.dto.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** F-NTF-05 공지 게시·열람·삭제 기본 흐름과 P1 */
@Component
@RequiredArgsConstructor
public class PostNotice {
    private final JdbcClient jdbc;
    private final DatabaseTime time;
    private final BusinessNumbers numbers;
    private final JsonMapper json;
    private final NoticeAudienceRequests requests;

    @Transactional
    public NoticeWriteResult.Posted execute(PostNoticeCommand command) {
        boolean important = "IMPORTANT".equals(command.getNoticeType());
        if (tooLong(command.getTitle(), 200) || tooLong(command.getBody(), 20000)) throw NTF_INVALID_REQUEST.failure();

        var regions = unique(command.getTenantIds());
        var roles = unique(command.getRoles());
        var sources = unique(command.getSources());
        if (important) {
            List<String> missing = new ArrayList<>();
            if (command.getTenantIds() == null) missing.add("지역(tenantIds)");
            if (roles.isEmpty()) missing.add("역할(roles)");
            if (roles.contains("CITIZEN") && sources.isEmpty()) missing.add("시민 대상 서비스(sources)");
            if (!missing.isEmpty())
                throw new BusinessException(
                        NTF_NOTICE_SCOPE_REQUIRED, "중요 공지에 " + String.join(", ", missing) + " 범위를 지정해 주세요.");
            if (!Set.of("CITIZEN", "DRIVER").containsAll(roles)) throw NTF_INVALID_REQUEST.failure();
        }
        OffsetDateTime postedAt = time.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.ofHours(9));
        OffsetDateTime until = deadline(command.getSendValidUntil(), postedAt);
        var audience = new LinkedHashMap<String, Object>();
        audience.put("tenantIds", regions);
        audience.put("roles", roles);
        if (important) {
            audience.put("sources", sources);
            audience.put("sendValidUntil", until);
        }
        String id = numbers.next();
        jdbc.sql("""
            INSERT INTO notice(notice_id,notice_type,title,body,audience,posted_at,posted_by,status)
            VALUES (?,?,?,?,?::jsonb,?,?,'POSTED')
            """)
                .params(
                        id,
                        command.getNoticeType(),
                        command.getTitle(),
                        command.getBody(),
                        json.writeValueAsString(audience),
                        postedAt,
                        command.getPostedBy())
                .update();
        if (important) requests.add(id, postedAt, until, regions, roles, sources);
        return NoticeWriteResult.Posted.builder()
                .noticeId(id)
                .noticeType(command.getNoticeType())
                .status("POSTED")
                .postedAt(postedAt)
                .personalSendStarted(important)
                .build();
    }

    private boolean tooLong(String value, int max) {
        return value.codePointCount(0, value.length()) > max;
    }

    private List<String> unique(@Nullable List<String> values) {
        return values == null ? List.of() : values.stream().distinct().toList();
    }

    private OffsetDateTime deadline(@Nullable String value, OffsetDateTime postedAt) {
        if (value == null) return postedAt.plusHours(24);
        try {
            var until = OffsetDateTime.parse(value).withOffsetSameInstant(postedAt.getOffset());
            if (!until.isAfter(postedAt) || until.getYear() > 9999) throw NTF_INVALID_REQUEST.failure();
            return until;
        } catch (DateTimeException invalid) {
            throw NTF_INVALID_REQUEST.failure();
        }
    }
}
