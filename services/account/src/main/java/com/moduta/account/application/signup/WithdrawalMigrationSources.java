package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.ACC_TEMPORARY_UNAVAILABLE;

import com.moduta.account.domain.PersonalData;
import com.moduta.common.core.error.BusinessException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-ACC-09 시민 회원 탈퇴, F-ACC-29 이관 회원 일괄 등록. 탈퇴 확정과 기관 철회가 같은 대기·보류 원천을 판정한다. */
@Component
@RequiredArgsConstructor
@Slf4j
public class WithdrawalMigrationSources {
    private final JdbcClient jdbc;
    private final PersonalData data;
    private final MigrationMatchKeys keys;

    public record Source(String tenant, String id) {}

    // 탈퇴 처리 중에 기간을 받아도 연결 전이면 대기다. 등록 전 보류는 접수에 남은 검사 판으로 대조한다.
    private static final String UNLINKED = """
            WITH unlinked AS (
                SELECT tenant_id,source_id,check_id,status='WAITING' AS waiting FROM migration_request
                WHERE account_id IS NULL AND (status='WAITING' OR (status='HELD' AND hold_reason IS NOT NULL))
                UNION ALL
                -- 현재 대기·보류 요청이 있으면 정정 전의 중복 접수 번호는 통지에만 쓰고 귀속 판정에서 뺀다.
                SELECT r.tenant_id,r.source_id,r.check_id,false FROM migration_receipt r
                WHERE r.closed_at IS NULL AND r.first_result='HELD' AND NOT EXISTS (
                    SELECT FROM migration_request q WHERE q.tenant_id=r.tenant_id
                      AND q.source_id=r.source_id AND (q.request_id=r.request_id OR q.status='WAITING'
                          OR (q.status='HELD' AND q.hold_reason IS NOT NULL)))
            )
            """;

    private static final String PROOF = """
            migration_identity_result(p,m) AS decision,
            p.account_id,p.phone_cipher,p.name_cipher,p.birth_date_cipher,
            p.phone_key AS current_phone,p.phone_key_version AS current_version,
            p.verified_at IS NOT NULL AND p.identity_key_source='PHONE_NAME' AND p.identity_key IS NOT NULL
                AND (m.birth_date_key IS NULL OR p.birth_date_key IS NOT NULL) AS verified,
            m.result,m.phone_key,m.phone_key_version,m.identity_key,m.identity_key_version,
            m.birth_date_key,m.birth_date_key_version
            """;

    public List<Source> lockForWithdrawal(String owner) {
        var phones = searchKeys(owner, false);
        return jdbc.sql(UNLINKED + "SELECT s.tenant_id,s.source_id,s.account_id IS NOT NULL AS linked," + PROOF + """
                FROM migration_source s
                LEFT JOIN (unlinked h JOIN migration_match m USING(tenant_id,source_id,check_id))
                    ON s.account_id IS NULL AND NOT s.is_closed AND h.tenant_id=s.tenant_id AND h.source_id=s.source_id
                      AND m.phone_key IN (:phones)
                LEFT JOIN citizen_profile p ON p.account_id=:owner
                WHERE s.account_id=:owner OR m.source_id IS NOT NULL
                ORDER BY s.tenant_id,s.source_id FOR UPDATE OF s
                """)
                .param("owner", owner)
                .param("phones", phones)
                .query(rs -> {
                    var sources = new LinkedHashSet<Source>();
                    while (rs.next()) {
                        if (rs.getBoolean("linked") || matches(rs))
                            sources.add(new Source(rs.getString("tenant_id"), rs.getString("source_id")));
                    }
                    return List.copyOf(sources);
                });
    }

    boolean withdrawalPending(String tenant, String source) {
        return jdbc.sql(UNLINKED + "SELECT " + PROOF + """
                FROM unlinked h JOIN migration_match m USING(tenant_id,source_id,check_id)
                JOIN citizen_profile p ON p.phone_key=m.phone_key OR p.phone_key_version<>m.phone_key_version
                JOIN account a ON a.account_id=p.account_id AND a.status='WITHDRAWING'
                WHERE h.tenant_id=? AND h.source_id=?
                """)
                .params(tenant, source)
                .query(rs -> {
                    while (rs.next()) if (matches(rs)) return true;
                    return false;
                });
    }

    // D-ACC-77 주입된 키 목록만 순회하면 필요한 이전 키가 빠진 경우를 감지할 수 없다.
    List<String> searchKeys(String owner, boolean restoring) {
        return jdbc.sql("""
                SELECT phone_key,phone_key_version,phone_cipher FROM citizen_profile
                WHERE account_id=? AND phone_key IS NOT NULL AND verified_at IS NOT NULL
                FOR UPDATE
                """).param(owner).query(rs -> {
            // 번호가 분리된 계정은 이미 연결된 원천만 잠근다. 빈 문자열은 어떤 검색값과도 일치하지 않는다.
            if (!rs.next()) return List.of("");
            var current = rs.getString("phone_key");
            long version = rs.getLong("phone_key_version");
            if (version == 1) return List.of(current);
            var previous = jdbc.sql(UNLINKED + """
                        SELECT DISTINCT m.phone_key_version FROM unlinked h JOIN migration_match m USING(tenant_id,source_id,check_id)
                        JOIN migration_source s ON s.tenant_id=h.tenant_id AND s.source_id=h.source_id
                        WHERE s.account_id IS NULL AND NOT s.is_closed AND m.result='CLEAR'
                          AND (NOT ? OR h.waiting)
                          AND (m.identity_key IS NOT NULL OR m.birth_date_key IS NOT NULL) AND m.phone_key_version<>?
                        """)
                    .params(restoring, version)
                    .query(Long.class)
                    .list();
            if (previous.isEmpty()) return List.of(current);
            var phone = data.open("citizen_profile", owner, "phone_cipher", rs.getBytes("phone_cipher"));
            if (!data.digest("phone", version, phone).equals(current)) throw ACC_TEMPORARY_UNAVAILABLE.failure();
            var values = new ArrayList<String>();
            values.add(current);
            for (long old : previous) {
                try {
                    values.add(data.digest("phone", old, phone));
                } catch (BusinessException unavailable) {
                    // 탈퇴 확정은 하나라도 빠지면 안 된다. 원복 뒤에는 읽을 수 있는 판부터 처리한다.
                    if (!restoring) throw unavailable;
                    log.warn("이전 번호 키를 읽지 못한 이관 대기는 만료 정리 때 다시 대조합니다.");
                }
            }
            return values;
        });
    }

    private boolean matches(ResultSet row) throws SQLException {
        var decision = row.getString("decision");
        if (!"UNVERIFIABLE".equals(decision)) return "MATCH".equals(decision);
        if (!row.getBoolean("verified") || !"CLEAR".equals(row.getString("result"))) return false;
        var name = row.getString("identity_key");
        var birth = row.getString("birth_date_key");
        if (name == null && birth == null) return false;

        // 기관의 검사 값은 덮어쓰지 않고, 검증한 프로필을 검사 당시 버전으로 대조한다.
        var owner = row.getString("account_id");
        var phone = data.open("citizen_profile", owner, "phone_cipher", row.getBytes("phone_cipher"));
        if (!data.digest("phone", row.getLong("current_version"), phone).equals(row.getString("current_phone")))
            throw ACC_TEMPORARY_UNAVAILABLE.failure();
        long version = row.getLong("phone_key_version");
        if (!data.digest("phone", version, phone).equals(row.getString("phone_key"))) return false;
        var original = new MigrationMatchKeys.Keys(
                row.getString("phone_key"),
                version,
                name,
                row.getObject("identity_key_version", Long.class),
                birth,
                row.getObject("birth_date_key_version", Long.class));
        return original.equals(keys.derive(
                phone,
                name == null ? null : data.open("citizen_profile", owner, "name_cipher", row.getBytes("name_cipher")),
                birth == null
                        ? null
                        : data.open("citizen_profile", owner, "birth_date_cipher", row.getBytes("birth_date_cipher")),
                version,
                original.nameVersion(),
                original.birthVersion()));
    }
}
