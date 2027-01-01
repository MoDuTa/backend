package com.moduta.notification.application.notice;

import static com.moduta.notification.domain.NotificationError.*;

import com.moduta.common.core.response.PageSlice;
import com.moduta.common.core.user.UserRole;
import com.moduta.notification.application.notice.dto.*;
import com.moduta.notification.application.notice.dto.NoticeCommand.NoticeKey;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.SignStyle;
import java.time.temporal.ChronoField;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-NTF-05 공지 게시·열람·삭제 A1. 목록과 직접 링크에서 같은 게시 대상 조건을 적용한다. */
@Service
@RequiredArgsConstructor
public class ReadNotices {
    private final JdbcClient jdbc;

    // pgJDBC는 기원전 4713년보다 이른 OffsetDateTime을 -infinity로 보낸다.
    // PostgreSQL의 첫 유한 시각(기원전 4714년 11월 24일)도 비교할 수 있게 연대와 함께 전달한다.
    private static final DateTimeFormatter CURSOR_TIME = new DateTimeFormatterBuilder()
            .appendValue(ChronoField.YEAR_OF_ERA, 4, 6, SignStyle.NOT_NEGATIVE)
            .appendPattern("-MM-dd HH:mm:ss.SSSSSSxxx G")
            .toFormatter(Locale.ENGLISH)
            .withZone(ZoneOffset.UTC);

    // 정책 공지의 지역은 tenant_id에, 여러 지역을 지정한 운영 공지의 지역은 audience에 있다.
    private static final String VISIBLE = """
            FROM notice n
            CROSS JOIN LATERAL (
                SELECT coalesce(n.audience->'roles', '[]'::jsonb) AS roles,
                       CASE WHEN n.notice_type IN ('GENERAL', 'IMPORTANT') AND n.audience->'tenantIds' <> '[]'::jsonb
                                 THEN n.audience->'tenantIds'
                            WHEN n.tenant_id IS NOT NULL THEN jsonb_build_array(n.tenant_id)
                            ELSE coalesce(n.audience->'tenantIds', '[]'::jsonb) END AS regions
            ) scope
            WHERE jsonb_typeof(n.audience) = 'object'
              AND jsonb_typeof(roles) = 'array' AND jsonb_typeof(regions) = 'array'
              AND (roles = '[]'::jsonb OR jsonb_exists(roles, :role))
              AND (n.notice_type <> 'IMPORTANT' OR (roles <> '[]'::jsonb AND jsonb_exists(n.audience, 'tenantIds')))
              AND (n.tenant_id IS NULL OR jsonb_exists(regions, n.tenant_id))
              AND (n.notice_type <> 'POLICY' OR n.audience->'tenantIds' IS NULL
                   OR (jsonb_typeof(n.audience->'tenantIds') = 'array' AND n.audience->'tenantIds' <@ regions))
            """;

    @Transactional(readOnly = true)
    public PageSlice<NoticeResult, NoticeKey> execute(NoticeCommand command) {
        boolean local = switch (command.getRole()) {
            case DRIVER, TENANT_MASTER, TENANT_GENERAL -> true;
            case CITIZEN, CENTRAL_MASTER, CENTRAL_GENERAL, BILLING_OPERATOR, ROOT, ACCOUNT_OPERATOR -> false;
        };
        boolean unrestrictedOnly = command.getRole() == UserRole.ACCOUNT_OPERATOR;
        if (command.getTenantId() != null && (local || unrestrictedOnly)) throw NTF_INVALID_REQUEST.failure();

        boolean detail = command.getNoticeId() != null;
        var sql = new StringBuilder("SELECT notice_id, notice_type, title, posted_at, effective_at, status, "
                + "ARRAY(SELECT jsonb_array_elements_text(regions)) AS tenant_ids ");
        if (detail) sql.append(", body, document_ref, version_id ");
        sql.append(VISIBLE);
        var params = new HashMap<String, Object>();
        params.put("role", command.getRole().name());
        if (unrestrictedOnly) {
            // D-NTF-54 본인 역할을 명시한 경우에도 전체 공지가 아니다.
            sql.append(" AND roles = '[]'::jsonb AND regions = '[]'::jsonb");
        } else if (local) {
            if (command.getUserTenantId() == null || "000".equals(command.getUserTenantId()))
                throw NTF_INVALID_REQUEST.failure();
            sql.append(" AND (regions = '[]'::jsonb OR jsonb_exists(regions, :userTenant))");
            params.put("userTenant", command.getUserTenantId());
        }
        if (detail) {
            sql.append(" AND notice_id = :id");
            params.put("id", command.getNoticeId());
        } else {
            sql.append(" AND status = 'POSTED'");
            if (command.getTenantId() != null) {
                sql.append(" AND jsonb_exists(regions, :tenant)");
                params.put("tenant", command.getTenantId());
            }
            if (command.getNoticeType() != null) {
                sql.append(" AND notice_type = :type");
                params.put("type", command.getNoticeType());
            }
            var after = command.getAfter();
            if (after != null) {
                sql.append("""
                         AND (posted_at < CAST(:time AS timestamptz)
                              OR (posted_at = CAST(:time AS timestamptz) AND notice_id > :lastId))
                        """);
                params.put("time", CURSOR_TIME.format(after.postedAt()));
                params.put("lastId", after.noticeId());
            }
            sql.append(" ORDER BY posted_at DESC, notice_id ASC LIMIT :limit");
            params.put("limit", command.getSize() + 1);
        }
        var rows = jdbc.sql(sql.toString())
                .params(params)
                .query((rs, row) -> read(rs, detail))
                .list();
        if (detail && rows.isEmpty()) throw NTF_NOTICE_NOT_FOUND.failure();
        return PageSlice.of(
                rows,
                command.getSize(),
                row -> new NoticeKey(row.getPostedAt().withOffsetSameInstant(ZoneOffset.UTC), row.getNoticeId()));
    }

    private NoticeResult read(ResultSet rs, boolean detail) throws SQLException {
        if ("REMOVED".equals(rs.getString("status"))) throw NTF_NOTICE_REMOVED.failure();
        var regions = Arrays.stream((String[]) rs.getArray("tenant_ids").getArray())
                .distinct()
                .toList();
        var result = NoticeResult.builder()
                .noticeId(rs.getString("notice_id"))
                .noticeType(rs.getString("notice_type"))
                .title(rs.getString("title"))
                .postedAt(rs.getObject("posted_at", OffsetDateTime.class).withOffsetSameInstant(ZoneOffset.ofHours(9)))
                .effectiveAt(koreanTime(rs.getObject("effective_at", OffsetDateTime.class)))
                .tenantId(regions.size() == 1 ? regions.getFirst() : null)
                .tenantIds(regions);
        if (detail)
            result.body(rs.getString("body"))
                    .versionId(rs.getString("version_id"))
                    .documentRef(rs.getString("document_ref"));
        return result.build();
    }

    private @Nullable OffsetDateTime koreanTime(@Nullable OffsetDateTime time) {
        return time == null ? null : time.withOffsetSameInstant(ZoneOffset.ofHours(9));
    }
}
