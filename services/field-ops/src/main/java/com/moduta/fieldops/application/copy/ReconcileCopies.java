package com.moduta.fieldops.application.copy;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.fieldops.application.port.CopySource;
import com.moduta.fieldops.domain.copy.CopyTarget;
import java.time.*;
import java.util.HashSet;
import java.util.List;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** F-FOP-11 하루 한 번 사본 버전 대조. 원본 조회는 트랜잭션 밖에서, 응답 누락 시 같은 구간부터 재시도한다. */
@Service
@RequiredArgsConstructor
public class ReconcileCopies {
    private final JdbcClient jdbc;
    private final CopySource source;
    private final ApplyCopy apply;
    private final Clock clock;
    private final TransactionTemplate tx;

    private record Checkpoint(@Nullable String resumeCursor) {}

    private record Version(String id, long version) {}

    public void execute(CopyTarget target) {
        LocalDate today = LocalDate.now(clock.withZone(ZoneId.of("Asia/Seoul")));
        var claim = jdbc.sql("""
                insert into copy_sync(target,last_run_on) values(?,?)
                on conflict(target) do update set last_run_on=excluded.last_run_on
                where copy_sync.last_run_on is null or copy_sync.last_run_on<excluded.last_run_on
                returning resume_cursor
                """)
                .params(target.name(), today)
                .query(Checkpoint.class)
                .optional();
        if (claim.isEmpty()) return;
        String cursor = claim.orElseThrow().resumeCursor();
        var seen = new HashSet<String>();
        if (cursor != null) seen.add(cursor);
        do {
            var page = source.versions(target, cursor);
            cursor = page.next();
            if (cursor != null && !seen.add(cursor)) throw new IllegalStateException("반복된 사본 커서");
            reconcile(target, page.rows());
            int updated = jdbc.sql("""
                    update copy_sync set resume_cursor=:cursor,last_success_at=case when :cursor::text is null then now() else last_success_at end
                    where target=:target and last_run_on=:today
                    """)
                    .param("cursor", cursor)
                    .param("target", target.name())
                    .param("today", today)
                    .update();
            if (updated != 1) return;
        } while (cursor != null);
    }

    private void reconcile(CopyTarget target, JsonNode rows) {
        var expected = new TreeMap<String, Long>();
        for (var row : rows) {
            var item = version(target, row);
            if (expected.put(item.id(), item.version()) != null) throw new IllegalArgumentException("중복된 사본 번호");
        }
        if (expected.isEmpty()) return;
        var local = jdbc.sql(target.query)
                .param("ids", expected.keySet())
                .query((rs, index) -> new Version(rs.getString(1), rs.getLong(2)))
                .list();
        for (var current : local) {
            if (current.version() >= expected.getOrDefault(current.id(), 0L)) expected.remove(current.id());
        }
        var ids = List.copyOf(expected.keySet());
        int limit = switch (target) {
            case DRIVER -> 1;
            case STATION -> 500;
            case CENTER -> 50;
        };
        for (int i = 0; i < ids.size(); i += limit) {
            var batch = ids.subList(i, Math.min(ids.size(), i + limit));
            List<JsonNode> details;
            try {
                details = source.details(target, batch);
            } catch (RemoteCallException e) {
                // ACC-60은 단건이다. 목록 조회 후 사라진 기사만 기존 사본을 보존한다.
                if (target == CopyTarget.DRIVER
                        && "account".equals(e.getTarget())
                        && Integer.valueOf(404).equals(e.getStatus())
                        && e.hasCode("ACC_DRIVER_NOT_FOUND")) continue;
                throw e;
            }
            var missing = new HashSet<>(batch);
            for (var row : details) {
                var item = version(target, row);
                if (!missing.remove(item.id()) || item.version() < expected.getOrDefault(item.id(), 0L))
                    throw new IllegalArgumentException("사본 응답 불일치");
            }
            if (!missing.isEmpty()) throw new IllegalStateException("요청한 사본 누락");
            tx.executeWithoutResult(status -> details.forEach(row -> apply.execute(target, row)));
        }
    }

    private static Version version(CopyTarget target, JsonNode row) {
        var id = row.path(target.key);
        var v = row.path(target.version);
        if (!id.isString()
                || id.asString().isBlank()
                || !v.isIntegralNumber()
                || !v.canConvertToLong()
                || v.asLong() < 0) throw new IllegalArgumentException("사본 번호 또는 버전 오류");
        return new Version(id.asString(), v.asLong());
    }
}
