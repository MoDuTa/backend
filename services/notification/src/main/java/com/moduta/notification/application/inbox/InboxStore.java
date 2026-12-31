package com.moduta.notification.application.inbox;

import static com.moduta.notification.domain.NotificationError.NTF_NOTIFICATION_NOT_FOUND;

import com.moduta.common.core.response.PageSlice;
import com.moduta.notification.application.inbox.dto.InboxCommand.InboxKey;
import com.moduta.notification.application.inbox.dto.InboxResult.Item;
import java.sql.*;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-NTF-02 내 알림 확인. 공유 알림도 읽음은 요청 계정 한 명의 기록만 붙인다. */
@Repository
@RequiredArgsConstructor
class InboxStore {
    private static final String ITEM = """
            SELECT i.notification_id, r.source_service, r.kind, i.title, i.body, r.occurred_at,
                   i.received_at, rr.read_at, i.tenant_id, r.business_ref, r.notice_id, i.mark_reason, i.marked_at
            """;
    private static final String SCOPE = """
            FROM send_request r JOIN inbox_item i ON i.request_id = r.request_id
            LEFT JOIN read_receipt rr ON rr.notification_id = i.notification_id AND rr.account_id = :account
            WHERE r.target_type = :type AND r.target_id = :target
            """;
    private static final String RECENT = " AND i.received_at > :cutoff";
    private final JdbcClient jdbc;
    private final JsonMapper json;

    private JdbcClient.StatementSpec scoped(InboxScope scope, String select, String suffix) {
        String tenant = scope.tenantId();
        var query = jdbc.sql(select + SCOPE + (tenant == null ? "" : " AND r.tenant_id = :tenant") + suffix)
                .param("account", scope.accountId())
                .param("type", scope.targetType())
                .param("target", scope.targetId());
        return tenant == null ? query : query.param("tenant", tenant);
    }

    PageSlice<Item, InboxKey> list(InboxScope scope, OffsetDateTime cutoff, @Nullable InboxKey after, int size) {
        String cursor = after == null ? "" : """
                 AND (i.received_at < :received OR (i.received_at = :received AND i.notification_id > :id))
                """;
        var query = scoped(
                        scope,
                        ITEM,
                        RECENT + cursor + " ORDER BY i.received_at DESC, i.notification_id ASC LIMIT :limit")
                .param("cutoff", cutoff)
                .param("limit", size + 1);
        if (after != null) query.param("received", after.receivedAt()).param("id", after.notificationId());
        var rows = query.query((rs, row) -> item(rs)).list();
        return PageSlice.of(rows, size, i -> new InboxKey(i.receivedAt(), i.notificationId()));
    }

    long unread(InboxScope scope, OffsetDateTime cutoff) {
        return scoped(scope, "SELECT count(*) ", RECENT + " AND rr.notification_id IS NULL")
                .param("cutoff", cutoff)
                .query(Long.class)
                .single();
    }

    record Detail(Item item, JsonNode params) {}

    Detail lockVisible(InboxScope scope, String notificationId) {
        // 배정 변경 표시가 열람 도중 바뀌지 않게 한다. 같은 공유 알림을 여는 다른 계정은 기다리지 않는다.
        return scoped(scope, ITEM + ", r.payload ", " AND i.notification_id = :id FOR SHARE OF i")
                .param("id", notificationId)
                .query((rs, row) -> {
                    Item item = item(rs);
                    var params = json.createObjectNode();
                    var payload = json.readTree(rs.getString("payload"));
                    for (String field : InboxMessageFields.forKind(item.kind())) {
                        var value = payload.get(field);
                        if (value != null && value.isValueNode()) params.set(field, value);
                    }
                    return new Detail(item, params);
                })
                .optional()
                .orElseThrow(NTF_NOTIFICATION_NOT_FOUND::failure);
    }

    boolean recordFirstRead(Item item, String accountId, OffsetDateTime now) {
        return jdbc.sql("""
                INSERT INTO read_receipt(notification_id, account_id, tenant_id, read_at)
                VALUES (?, ?, ?, ?)
                ON CONFLICT (notification_id, account_id) DO NOTHING
                """)
                        .param(item.notificationId())
                        .param(accountId)
                        .param(item.tenantId())
                        .param(now)
                        .update()
                == 1;
    }

    OffsetDateTime firstReadAt(String notificationId, String accountId) {
        // 동시 삽입이 먼저 커밋한 행은 다음 문장에서 보인다.
        return jdbc.sql("SELECT read_at FROM read_receipt WHERE notification_id = ? AND account_id = ?")
                .params(notificationId, accountId)
                .query(OffsetDateTime.class)
                .single();
    }

    private static Item item(ResultSet rs) throws SQLException {
        return new Item(
                rs.getString("notification_id"),
                rs.getString("source_service"),
                rs.getString("kind"),
                rs.getString("title"),
                rs.getString("body"),
                rs.getObject("occurred_at", OffsetDateTime.class),
                rs.getObject("received_at", OffsetDateTime.class),
                rs.getObject("read_at", OffsetDateTime.class),
                rs.getString("tenant_id"),
                rs.getString("business_ref"),
                rs.getString("notice_id"),
                rs.getString("mark_reason"),
                rs.getObject("marked_at", OffsetDateTime.class));
    }
}
