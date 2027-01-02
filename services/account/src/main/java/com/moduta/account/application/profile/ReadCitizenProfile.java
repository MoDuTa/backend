package com.moduta.account.application.profile;

import static com.moduta.account.domain.AccountError.ACC_TEMPORARY_UNAVAILABLE;

import com.moduta.account.config.MigrationAgencies;
import com.moduta.account.domain.PersonalData;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-ACC-08 시민 내 정보 조회. */
@Service
@RequiredArgsConstructor
@EnableConfigurationProperties(MigrationAgencies.class)
public class ReadCitizenProfile {
    private final JdbcClient jdbc;
    private final PersonalData data;
    private final MigrationAgencies agencies;
    private final Optional<ApprovedMigrationNotices> notices;

    public record LoginMethods(boolean hasPassword, boolean isKakaoLinked, boolean isNaverLinked) {}

    public record Source(String tenantId, String orgName, String serviceName) {}

    public record Notice(
            String orgName, String reason, OffsetDateTime endedAt, String contact, OffsetDateTime expiresAt) {}

    public record Result(
            String userId,
            String loginId,
            String phone,
            String name,
            OffsetDateTime joinedAt,
            LoginMethods loginMethods,
            List<Source> migrationSources,
            List<Notice> migrationNotices,
            boolean isMigrationInfoAvailable) {}

    private record Profile(String loginId, String phone, String name, OffsetDateTime joinedAt, LoginMethods methods) {}

    @Transactional(readOnly = true)
    public Result execute(String userId) {
        // RT-GWY-68의 10초 안에 계정 오류와 이관 영역 오류를 구분해 응답한다. 이 트랜잭션에만 적용한다.
        jdbc.sql("SET LOCAL statement_timeout = '2s'").update();
        var profile = jdbc.sql("""
                SELECT a.login_id, p.phone_cipher, p.name_cipher, a.joined_at,
                       EXISTS (SELECT FROM social_link WHERE account_id=a.account_id AND provider='KAKAO') AS kakao,
                       EXISTS (SELECT FROM social_link WHERE account_id=a.account_id AND provider='NAVER') AS naver
                FROM account a JOIN citizen_profile p USING (account_id)
                WHERE a.account_id=? AND a.role_code='CITIZEN' AND a.status='ACTIVE'
                  AND a.login_id IS NOT NULL AND a.password_hash IS NOT NULL AND a.joined_at IS NOT NULL
                  AND p.phone_cipher IS NOT NULL AND p.name_cipher IS NOT NULL
                """)
                .param(userId)
                .query((r, n) -> new Profile(
                        r.getString("login_id"),
                        data.open("citizen_profile", userId, "phone_cipher", r.getBytes("phone_cipher")),
                        data.open("citizen_profile", userId, "name_cipher", r.getBytes("name_cipher")),
                        r.getTimestamp("joined_at").toInstant().atOffset(ZoneOffset.ofHours(9)),
                        new LoginMethods(true, r.getBoolean("kakao"), r.getBoolean("naver"))))
                .optional()
                .orElseThrow(ACC_TEMPORARY_UNAVAILABLE::failure);

        var migration = migration(userId);
        List<Notice> approved = List.of();
        if (migration.available() && notices.isPresent()) {
            try {
                approved = notices.get().forCitizen(userId);
            } catch (DataAccessException e) {
                migration = Migration.UNAVAILABLE;
            }
        }
        return new Result(
                userId,
                profile.loginId(),
                profile.phone(),
                profile.name(),
                profile.joinedAt(),
                profile.methods(),
                migration.sources(),
                approved,
                migration.available());
    }

    private record Agency(String tenantId, String legacyOrgId, String serviceName) {}

    private record Migration(List<Source> sources, boolean available) {
        static final Migration UNAVAILABLE = new Migration(List.of(), false);
    }

    private Migration migration(String userId) {
        // 본인과 지금도 연결된 원천만 조회한다. 지역별 중복 제거는 앱에서 기관 목록을 받은 뒤 한다.
        List<Agency> rows;
        try {
            rows = jdbc.sql("""
                SELECT DISTINCT r.tenant_id, b.legacy_org_id, c.service_name
                FROM migration_request r
                JOIN migration_source s USING (tenant_id, source_id, account_id)
                JOIN migration_scope b USING (tenant_id, migration_id)
                JOIN migration_check c USING (tenant_id, legacy_org_id, check_id)
                JOIN migration_agency g USING (tenant_id, legacy_org_id)
                JOIN tenant_followup f USING (tenant_id)
                WHERE r.account_id=? AND r.status='REGISTERED' AND r.hold_reason IS NULL
                  AND NOT s.is_closed AND f.ended_at IS NULL
                  AND migration_link_allowed(f.service_opened_at,s.retention_years,clock_timestamp())
                  AND (g.retention_until>statement_timestamp()
                       OR (g.retention_until IS NULL AND f.service_opened_at IS NULL))
                ORDER BY r.tenant_id, b.legacy_org_id, c.service_name
                """)
                    .param(userId)
                    .query((r, n) -> new Agency(r.getString(1), r.getString(2), r.getString(3)))
                    .list();
        } catch (DataAccessException e) {
            return Migration.UNAVAILABLE;
        }
        var sources = new ArrayList<Source>();
        for (var row : rows) {
            String name = agencies.name(row.tenantId(), row.legacyOrgId());
            if (name == null) return Migration.UNAVAILABLE;
            sources.add(new Source(row.tenantId(), name, row.serviceName()));
        }
        return new Migration(sources, true);
    }
}
