package com.moduta.notification.application.audience;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.notification.application.audience.AudienceStore.Publication;
import java.time.OffsetDateTime;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-NTF-03 알림 저장 및 전송. 중요 공지의 알림함과 최초 기기별 판정을 함께 남긴다. */
@Repository
@RequiredArgsConstructor
class NoticeInbox {
    private final BusinessNumbers numbers;
    private final JdbcTemplate jdbc;
    private final JdbcClient client;

    void save(Publication notice, @Nullable String tenant, List<String> members, OffsetDateTime now) {
        var requests = new LinkedHashMap<String, String>();
        var messages = new ArrayList<Object[]>();
        var items = new ArrayList<Object[]>();
        // 저장 시작 시점의 등록을 한 번에 읽고 이후 추가된 기기로는 보내지 않는다.
        var devices = devices(members, now);
        for (var account : members) {
            String request = numbers.next();
            requests.put(account, request);
            messages.add(new Object[] {
                request, notice.id(), tenant, account, notice.id(), notice.postedAt(), now, notice.until()
            });
            items.add(new Object[] {numbers.next(), tenant, request, notice.title(), notice.body(), now});
        }
        jdbc.batchUpdate("""
            INSERT INTO send_request(request_id,source_service,kind,cause_id,tenant_id,target_type,target_id,
                                     notice_id,occurred_at,requested_at,priority,expires_at,payload)
            VALUES (?,'NOTIFICATION','NTF_IMPORTANT_NOTICE',?,?,'APP',?,?,?,?,'BULK',?,'{}')
            """, messages);
        jdbc.batchUpdate("""
            INSERT INTO inbox_item(notification_id,tenant_id,request_id,title,body,received_at)
            VALUES (?,?,?,?,?,?)
            """, items);
        var deliveries = new ArrayList<Object[]>();
        var skipped = new ArrayList<Object[]>();
        for (var device : devices) {
            String delivery = numbers.next();
            String reason = device.reason();
            deliveries.add(new Object[] {
                delivery,
                requests.get(device.account()),
                tenant,
                device.key(),
                device.account(),
                device.session(),
                device.revision(),
                device.token(),
                notice.until(),
                reason == null ? "PENDING" : "SKIPPED",
                reason == null ? now : null
            });
            if (reason != null) skipped.add(new Object[] {delivery, tenant, now, now, reason});
        }
        jdbc.batchUpdate("""
            INSERT INTO delivery(delivery_id,request_id,tenant_id,channel,destination_key,recipient_id,session_id,
                                 registration_revision,token_key,expires_at,status,next_attempt_at)
            VALUES (?,?,?,'PUSH',?,?,?,?,?,?,?,?)
            """, deliveries);
        if (!skipped.isEmpty()) jdbc.batchUpdate("""
            INSERT INTO delivery_attempt(delivery_id,attempt_no,tenant_id,attempted_at,finished_at,result,reason)
            VALUES (?,1,?,?,?,'SKIPPED',?)
            """, skipped);
    }

    private record Device(
            String account,
            String key,
            @Nullable String session,
            @Nullable Long revision,
            @Nullable String token,
            @Nullable String reason) {}

    private List<Device> devices(List<String> members, OffsetDateTime now) {
        return client.sql("""
            SELECT m.account_id,coalesce(encode(sha256(convert_to(p.device_id,'UTF8')),'hex'),'NOT_REGISTERED'),
                   r.session_id,r.revision,r.token_key,
                   CASE WHEN a.account_id IS NOT NULL THEN 'WITHDRAWN'
                        WHEN p.os_permission='DENIED' THEN 'OS_PERMISSION_DENIED'
                        WHEN p.choice<>'ON' THEN 'CHOICE_OFF'
                        WHEN p.os_permission<>'GRANTED' THEN 'OS_PERMISSION_DENIED'
                        WHEN r.device_id IS NULL THEN 'NOT_REGISTERED'
                        WHEN nullif(trim(r.session_id),'') IS NULL OR r.absolute_expires_at IS NULL THEN 'SESSION_INFO_MISSING'
                        WHEN b.session_id IS NOT NULL THEN 'SESSION_ENDED'
                        WHEN r.absolute_expires_at<=? THEN 'SESSION_EXPIRED'
                        WHEN c.is_revoked IS NOT FALSE OR c.revision<>p.revision OR r.revision>p.revision
                            THEN 'REGISTRATION_REPLACED'
                   END
            FROM unnest(?::text[]) AS m(account_id)
            LEFT JOIN app_preference p ON p.account_id=m.account_id
            LEFT JOIN push_registration r ON r.account_id=p.account_id AND r.device_id=p.device_id
            LEFT JOIN device_cursor c ON c.device_id=p.device_id
            LEFT JOIN session_block b ON b.account_id=r.account_id AND b.session_id=r.session_id
            LEFT JOIN account_block a ON a.account_id=m.account_id
            """)
                .param(now)
                .param(members.toArray(String[]::new))
                .query((rs, n) -> new Device(
                        rs.getString(1),
                        rs.getString(2),
                        rs.getString(3),
                        rs.getObject(4, Long.class),
                        rs.getString(5),
                        rs.getString(6)))
                .list();
    }
}
