package com.moduta.notification.application.audience;

import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.notification.application.audience.AudienceStore.Source;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** F-NTF-05 공지 게시·열람·삭제 P1-3. 게시 당시 범위에서 첫 회신과 누락 묶음을 구분한다. */
@Component
@RequiredArgsConstructor
public class RecoverNoticeAudience {
    private final AudienceStore store;
    private final JdbcClient jdbc;
    private final DatabaseTime time;
    private final Outbox outbox;
    private final JsonMapper json;

    @Transactional
    public void execute(String id) {
        var notice = store.lock(id).orElse(null);
        if (notice == null) return;
        var now = time.now().atOffset(ZoneOffset.ofHours(9));
        if (!now.isBefore(notice.until())) return;
        for (var source : store.sources(id)) {
            List<Integer> missing = source.total() == null ? List.of() : missing(id, source);
            if (source.total() != null && missing.isEmpty()) continue;
            String type = source.total() == null ? "CHECK" : "RECOVERY";
            if (requested(id, source, type, missing)) continue;
            new AudienceRequest(
                            id,
                            notice.postedAt().withOffsetSameInstant(now.getOffset()),
                            source.service(),
                            source.scope(),
                            source.tenant(),
                            source.scope().split(":", 3)[1],
                            type,
                            missing,
                            notice.until())
                    .enqueue(outbox, now);
        }
    }

    private List<Integer> missing(String id, Source source) {
        return jdbc.sql("""
            SELECT n FROM generate_series(1,?::int) AS g(n)
            WHERE NOT EXISTS(SELECT FROM audience_batch b WHERE b.notice_id=? AND b.source_service=?
                AND b.scope_key=? AND b.tenant_id IS NOT DISTINCT FROM ? AND b.batch_no=g.n)
            ORDER BY n
            """)
                .param(source.total())
                .params(id, source.service(), source.scope())
                .param(source.tenant())
                .query(Integer.class)
                .list();
    }

    // 공지 잠금 안에서 직전 복구와 같은 요청을 거른다. 발행 실패 재시도는 공통 아웃박스가 맡는다.
    private boolean requested(String id, Source source, String type, List<Integer> missing) {
        return jdbc.sql("""
            SELECT EXISTS(SELECT FROM outbox_event WHERE event_type='EV-NTF-02' AND message_key=?
                AND payload->>'sourceService'=? AND payload->>'scopeKey'=? AND payload->>'requestType'=?
                AND payload->'missingBatchNos'=?::jsonb AND tenant_id IS NOT DISTINCT FROM ?)
            """)
                .params(id, source.service(), source.scope(), type, json.writeValueAsString(missing))
                .param(source.tenant())
                .query(Boolean.class)
                .single();
    }
}
