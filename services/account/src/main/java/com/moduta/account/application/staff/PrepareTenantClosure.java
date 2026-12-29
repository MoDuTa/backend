package com.moduta.account.application.staff;

import com.moduta.account.application.port.SessionReplica;
import com.moduta.account.domain.SessionStore;
import java.time.Clock;
import java.util.ArrayList;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** F-ACC-23 지자체 상태 변경 반영. 종료를 저장하기 전에 현재 세션을 원본 확인으로 전환한다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class PrepareTenantClosure {
    private final JdbcClient jdbc;
    private final SessionReplica cache;
    private final SessionStore sessions;
    private final Clock clock;

    private record Target(String id, long no) {}

    public void execute(TenantChange change, Runnable persist) {
        if (change.ended() == null) {
            persist.run();
            return;
        }
        var failed = new ArrayList<String>();
        var targets = jdbc.sql("""
            SELECT s.account_id,s.record_no FROM login_session s
            JOIN tenant_followup f USING(tenant_id)
            WHERE f.tenant_id=? AND f.ended_at IS NULL AND f.applied_no<?
            """)
                .params(change.tenant(), change.applied())
                .query((r, n) -> new Target(r.getString(1), r.getLong(2)))
                .list();
        for (var target : targets) {
            try {
                if (cache.prepare(target.id(), target.no() + 1)) continue;
            } catch (DataAccessException e) {
                // Redis 장애가 다른 계정의 표시나 DB의 종료 사실 저장까지 막지 않도록 한다.
            }
            failed.add(target.id());
        }
        persist.run();
        // 오래 걸릴 수 있는 계정별 후속 처리에 앞서, 확정된 원본으로 실패한 사본부터 차단한다.
        for (String id : failed) {
            try {
                sessions.find(id, false)
                        .filter(state ->
                                change.tenant().equals(state.tenantId()) && "TERMINATED".equals(state.stopReason()))
                        .ifPresent(state -> cache.publish(state.current(clock.instant())));
            } catch (DataAccessException e) {
                log.warn("종료된 세션의 차단 사본을 F-ACC-20에서 다시 반영합니다. 지자체={}", change.tenant());
            }
        }
    }
}
