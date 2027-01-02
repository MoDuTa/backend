package com.moduta.account.application.signup;

import java.util.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-09 시민 회원 탈퇴, F-ACC-29 이관 회원 일괄 등록. 원복을 확정한 뒤 기간 수신 대기를 원천별로 대조한다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class RecheckRestoredMigrations {
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final WithdrawalMigrationSources sources;
    private final CloseMigration close;
    private final MigrationLinks links;

    private static final String WAITING = """
            FROM migration_source s JOIN migration_request r USING(tenant_id,source_id)
            JOIN migration_match m USING(tenant_id,source_id,check_id)
            WHERE r.status='WAITING' AND s.account_id IS NULL AND NOT s.is_closed
              AND m.result='CLEAR'
            """;

    private static final String RECEIVED = WAITING + " AND s.retention_years IS NOT NULL ";

    private record Candidate(String tenant, String source, String check, String currentPhone) {}

    // F-ACC-24. 원복 직후 중단된 경우도 DB의 원복 이력과 아직 열린 요청으로 찾는다.
    void recover() {
        String cursor = "";
        while (true) {
            // 기간을 받은 대기 건의 판만 페이지마다 한 번 구한다. 교체 중에는 프로필 판과 현재 판이 다를 수 있다.
            var owners = jdbc.sql("""
                    WITH waiting_versions AS MATERIALIZED (
                        SELECT v.phone_key_version
                        FROM (SELECT DISTINCT phone_key_version FROM migration_match WHERE result='CLEAR') v
                        WHERE EXISTS (SELECT
                    """ + RECEIVED + """
                            AND m.phone_key_version=v.phone_key_version)
                    )
                    SELECT a.account_id FROM account a JOIN citizen_profile p USING(account_id)
                    WHERE a.account_id>? AND a.status='ACTIVE' AND p.verified_at IS NOT NULL AND p.phone_key IS NOT NULL
                      AND EXISTS (SELECT FROM withdrawal_request w WHERE w.account_id=a.account_id AND w.status='RESTORED')
                      AND (EXISTS (SELECT FROM waiting_versions v WHERE v.phone_key_version<>p.phone_key_version)
                           OR EXISTS (SELECT
                    """ + RECEIVED + """
                               AND m.phone_key=p.phone_key))
                    ORDER BY a.account_id LIMIT 100
                    """)
                    .param(cursor)
                    .query(String.class)
                    .list();
            if (owners.isEmpty()) return;
            owners.forEach(this::execute);
            cursor = owners.getLast();
        }
    }

    public void execute(String owner) {
        List<Candidate> candidates;
        try {
            candidates = Objects.requireNonNull(tx.execute(status -> {
                var phones = sources.searchKeys(owner, true);
                return jdbc.sql("SELECT s.tenant_id,s.source_id,r.check_id " + WAITING + """
                        AND m.phone_key IN (:phones)
                        AND EXISTS (SELECT FROM withdrawal_request w WHERE w.account_id=:owner AND w.status='RESTORED'
                                    AND r.created_at<=w.updated_at)
                        ORDER BY s.tenant_id,s.source_id
                        """)
                        .param("phones", phones)
                        .param("owner", owner)
                        .query((r, n) ->
                                new Candidate(r.getString(1), r.getString(2), r.getString(3), phones.getFirst()))
                        .list();
            }));
        } catch (RuntimeException failure) {
            retryLater(failure);
            return;
        }
        for (var candidate : candidates) {
            try {
                tx.executeWithoutResult(status -> recheck(owner, candidate));
            } catch (RuntimeException failure) {
                retryLater(failure);
            }
        }
    }

    private void recheck(String owner, Candidate c) {
        // 후보 조회 뒤 번호 변경·재탈퇴·정정·다른 실행의 완료가 가능하다. 계정 → 원천 순으로 다시 확인한다.
        if (jdbc.sql("""
                SELECT a.account_id FROM account a JOIN citizen_profile p USING(account_id)
                WHERE a.account_id=? AND a.status='ACTIVE' AND p.phone_key=? AND p.verified_at IS NOT NULL
                FOR UPDATE OF a,p
                """)
                .params(owner, c.currentPhone())
                .query(String.class)
                .optional()
                .isEmpty()) return;
        // 이미 만료된 기간은 API-ACC-96이 번호 잠금 없이 반영할 수 있다. 원천을 잠근 뒤 수신 여부를 본다.
        if (!jdbc.sql("SELECT s.retention_years IS NOT NULL " + WAITING + """
                AND s.tenant_id=? AND s.source_id=? AND r.check_id=? FOR UPDATE OF s
                """)
                .params(c.tenant(), c.source(), c.check())
                .query(Boolean.class)
                .optional()
                .orElse(false)) return;
        if (!close.expire(c.tenant(), c.source())) links.afterRetention(c.tenant(), c.source());
    }

    private static void retryLater(RuntimeException failure) {
        log.warn("탈퇴 원복 후 이관 대조 실패. 만료 정리 때 다시 확인합니다. ({})", failure.getClass().getSimpleName());
    }
}
