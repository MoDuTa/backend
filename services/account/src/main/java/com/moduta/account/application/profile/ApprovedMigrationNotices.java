package com.moduta.account.application.profile;

import java.time.ZoneOffset;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;

/** F-ACC-08 시민 내 정보 조회. 기관 인증·철회 전달·앱 삭제 합의 전에는 운영 빈을 등록하지 않는다. */
@RequiredArgsConstructor
final class ApprovedMigrationNotices {
    private final JdbcClient jdbc;

    List<ReadCitizenProfile.Notice> forCitizen(String userId) {
        var offset = ZoneOffset.ofHours(9);
        return jdbc.sql("""
            SELECT org_name,reason,ended_at,contact,expires_at FROM approved_migration_notice
            WHERE account_id=? ORDER BY ended_at,org_name,contact
            """)
                .param(userId)
                .query((rs, n) -> new ReadCitizenProfile.Notice(
                        rs.getString(1),
                        rs.getString(2),
                        rs.getTimestamp(3).toInstant().atOffset(offset),
                        rs.getString(4),
                        rs.getTimestamp(5).toInstant().atOffset(offset)))
                .list();
    }
}
