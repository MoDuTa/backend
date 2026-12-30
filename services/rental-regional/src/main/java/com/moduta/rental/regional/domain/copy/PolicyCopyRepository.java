package com.moduta.rental.regional.domain.copy;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 정책 사본과 마지막으로 반영한 변경 순서(ERD 3.28, 3.29). */
@Repository
@RequiredArgsConstructor
public class PolicyCopyRepository {

    private static final String SELECT = """
            SELECT policy_version, change_seq, effective_at, charge_unit_minutes, unit_fee, grace_minutes, fee_cap,
                   theft_hours, loss_hours
            FROM policy_copy
            """;

    private final JdbcClient jdbc;

    /** 정책 사본을 바꾸는 쪽끼리 차례를 세우고, 마지막으로 반영한 변경 순서를 읽는다. 받은 적이 없으면 0이다. */
    public long lockLastChangeSeq() {
        jdbc.sql("INSERT INTO policy_sync (singleton_id) VALUES (1) ON CONFLICT (singleton_id) DO NOTHING")
                .update();
        return jdbc.sql("SELECT last_change_seq FROM policy_sync WHERE singleton_id = 1 FOR UPDATE")
                .query(Long.class)
                .single();
    }

    /** 잠그지 않고 읽는다. 대조할 때 원본과 비교하는 데 쓴다. */
    public long findLastChangeSeq() {
        return jdbc.sql("SELECT last_change_seq FROM policy_sync WHERE singleton_id = 1")
                .query(Long.class)
                .optional()
                .orElse(0L);
    }

    public void saveLastChangeSeq(long changeSeq) {
        jdbc.sql("UPDATE policy_sync SET last_change_seq = :changeSeq WHERE singleton_id = 1")
                .param("changeSeq", changeSeq)
                .update();
    }

    public void markChecked(OffsetDateTime now) {
        jdbc.sql("""
                INSERT INTO policy_sync (singleton_id, checked_at) VALUES (1, :now)
                ON CONFLICT (singleton_id) DO UPDATE SET checked_at = EXCLUDED.checked_at
                """).param("now", now).update();
    }

    /** 지금 시행 중인 버전. 시행 시각이 지난 것 가운데 가장 늦게 시행한 버전이고, 시행 시각이 같으면 나중에 바꾼 버전이다. */
    public Optional<PolicyVersion> findCurrent(OffsetDateTime now) {
        return jdbc.sql(SELECT + """
                WHERE effective_at <= :now
                ORDER BY effective_at DESC, change_seq DESC
                LIMIT 1
                """)
                .param("now", now)
                .query((rs, row) -> toVersion(rs))
                .optional();
    }

    public Optional<PolicyVersion> find(String policyVersion) {
        return jdbc.sql(SELECT + "WHERE policy_version = :policyVersion")
                .param("policyVersion", policyVersion)
                .query((rs, row) -> toVersion(rs))
                .optional();
    }

    private static PolicyVersion toVersion(ResultSet rs) throws SQLException {
        return PolicyVersion.of(
                rs.getString("policy_version"),
                rs.getLong("change_seq"),
                rs.getObject("effective_at", OffsetDateTime.class),
                rs.getObject("charge_unit_minutes", Integer.class),
                rs.getObject("unit_fee", Integer.class),
                rs.getObject("grace_minutes", Integer.class),
                rs.getObject("fee_cap", Integer.class),
                rs.getObject("theft_hours", Integer.class),
                rs.getObject("loss_hours", Integer.class));
    }

    /** 같은 버전이 다시 오면(이어받은 값 재계산) 받은 값으로 바꾼다. */
    public void save(PolicyVersion version) {
        jdbc.sql("""
                INSERT INTO policy_copy
                    (policy_version, change_seq, effective_at, charge_unit_minutes, unit_fee, grace_minutes, fee_cap,
                     theft_hours, loss_hours)
                VALUES (:policyVersion, :changeSeq, :effectiveAt, :chargeUnitMinutes, :unitFee, :graceMinutes, :feeCap,
                        :theftHours, :lossHours)
                ON CONFLICT (policy_version) DO UPDATE
                SET change_seq = EXCLUDED.change_seq, effective_at = EXCLUDED.effective_at,
                    charge_unit_minutes = EXCLUDED.charge_unit_minutes, unit_fee = EXCLUDED.unit_fee,
                    grace_minutes = EXCLUDED.grace_minutes, fee_cap = EXCLUDED.fee_cap,
                    theft_hours = EXCLUDED.theft_hours, loss_hours = EXCLUDED.loss_hours
                """)
                .param("policyVersion", version.policyVersion())
                .param("changeSeq", version.changeSeq())
                .param("effectiveAt", version.effectiveAt())
                .param("chargeUnitMinutes", version.chargeUnitMinutes())
                .param("unitFee", version.unitFee())
                .param("graceMinutes", version.graceMinutes())
                .param("feeCap", version.feeCap())
                .param("theftHours", version.theftHours())
                .param("lossHours", version.lossHours())
                .update();
    }

    public void delete(String policyVersion) {
        jdbc.sql("DELETE FROM policy_copy WHERE policy_version = :policyVersion")
                .param("policyVersion", policyVersion)
                .update();
    }

    /**
     * 받은 목록에 없으면서 현재 버전보다 늦게 시행하는 버전을 지운다. 현재 버전이 없으면 목록에 없는 버전을 모두 지운다.
     *
     * <p>시행 시각이 지났는지는 보지 않는다. 취소를 놓친 예약의 시행 시각이 지나 있으면 그 버전이 현재 버전이 되기 때문이다(D-RNT-180).
     */
    public void deleteUnlisted(PolicySnapshot snapshot) {
        String[] listed =
                snapshot.versions().stream().map(PolicyVersion::policyVersion).toArray(String[]::new);
        @Nullable PolicyVersion current = snapshot.current();
        if (current == null) {
            jdbc.sql("DELETE FROM policy_copy WHERE policy_version <> ALL(:listed)")
                    .param("listed", listed)
                    .update();
            return;
        }
        jdbc.sql("""
                DELETE FROM policy_copy
                WHERE policy_version <> ALL(:listed) AND (effective_at, change_seq) > (:effectiveAt, :changeSeq)
                """)
                .param("listed", listed)
                .param("effectiveAt", current.effectiveAt())
                .param("changeSeq", current.changeSeq())
                .update();
    }
}
