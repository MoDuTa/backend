package com.moduta.statistics.domain.usage;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-STT-01·03 PostgreSQL 기반 이용 집계 및 익명 키 저장소 구현. */
@Repository
@RequiredArgsConstructor
class UsageAggregateRepositoryImpl implements UsageAggregateRepository {

    private final JdbcClient jdbc;

    @Override
    public DailyLockRow lockOrCreateDaily(String tenantId, LocalDate useDate, Instant defaultReflectedAt) {
        jdbc.sql("""
                INSERT INTO usage_daily (tenant_id, use_date, rental_count, unique_users, reflected_at)
                VALUES (:tenantId, :useDate, 0, 0, :reflectedAt)
                ON CONFLICT (tenant_id, use_date) DO NOTHING
                """)
                .param("tenantId", tenantId)
                .param("useDate", Date.valueOf(useDate))
                .param("reflectedAt", Timestamp.from(defaultReflectedAt))
                .update();

        return jdbc.sql("""
                SELECT rental_count, unique_users
                  FROM usage_daily
                 WHERE tenant_id = :tenantId
                   AND use_date = :useDate
                   FOR UPDATE
                """)
                .param("tenantId", tenantId)
                .param("useDate", Date.valueOf(useDate))
                .query((rs, rowNum) ->
                        new DailyLockRow(rs.getInt("rental_count"), rs.getObject("unique_users", Integer.class)))
                .single();
    }

    @Override
    public int insertReflectedRentalIfAbsent(
            String rentalId, String tenantId, LocalDate startDate, boolean counted, String reflectSource) {
        return jdbc.sql("""
                INSERT INTO reflected_rental (rental_id, tenant_id, start_date, is_counted, reflect_source)
                VALUES (:rentalId, :tenantId, :startDate, :counted, :reflectSource)
                ON CONFLICT (rental_id) DO NOTHING
                """)
                .param("rentalId", rentalId)
                .param("tenantId", tenantId)
                .param("startDate", Date.valueOf(startDate))
                .param("counted", counted)
                .param("reflectSource", reflectSource)
                .update();
    }

    @Override
    public int insertDailyUserIfAbsent(String tenantId, LocalDate useDate, byte[] anonKey) {
        return jdbc.sql("""
                INSERT INTO daily_user (tenant_id, use_date, anon_key)
                VALUES (:tenantId, :useDate, :anonKey)
                ON CONFLICT (tenant_id, use_date, anon_key) DO NOTHING
                """)
                .param("tenantId", tenantId)
                .param("useDate", Date.valueOf(useDate))
                .param("anonKey", anonKey)
                .update();
    }

    @Override
    public void incrementUsageDaily(
            String tenantId, LocalDate useDate, int rentalDelta, int uniqueUserDelta, Instant reflectedAt) {
        jdbc.sql("""
                UPDATE usage_daily
                   SET rental_count = rental_count + :rentalDelta,
                       unique_users = CASE
                           WHEN unique_users IS NULL THEN NULL
                           ELSE unique_users + :uniqueUserDelta
                       END,
                       reflected_at = :reflectedAt
                 WHERE tenant_id = :tenantId
                   AND use_date = :useDate
                """)
                .param("rentalDelta", rentalDelta)
                .param("uniqueUserDelta", uniqueUserDelta)
                .param("reflectedAt", Timestamp.from(reflectedAt))
                .param("tenantId", tenantId)
                .param("useDate", Date.valueOf(useDate))
                .update();
    }

    @Override
    public List<DailyUsageRow> findDailyUsage(LocalDate startDate, LocalDate endDate, @Nullable String tenantId) {
        String sql = tenantId == null ? """
                  SELECT tenant_id, use_date, rental_count, unique_users, reflected_at
                    FROM usage_daily
                   WHERE use_date BETWEEN :startDate AND :endDate
                   ORDER BY use_date ASC, tenant_id ASC
                  """ : """
                  SELECT tenant_id, use_date, rental_count, unique_users, reflected_at
                    FROM usage_daily
                   WHERE tenant_id = :tenantId
                     AND use_date BETWEEN :startDate AND :endDate
                   ORDER BY use_date ASC
                  """;

        JdbcClient.StatementSpec spec =
                jdbc.sql(sql).param("startDate", Date.valueOf(startDate)).param("endDate", Date.valueOf(endDate));
        if (tenantId != null) {
            spec = spec.param("tenantId", tenantId);
        }
        return spec.query((rs, rowNum) -> new DailyUsageRow(
                        rs.getString("tenant_id"),
                        rs.getDate("use_date").toLocalDate(),
                        rs.getInt("rental_count"),
                        rs.getObject("unique_users", Integer.class),
                        rs.getTimestamp("reflected_at").toInstant()))
                .list();
    }

    @Override
    public long sumRentalCount(LocalDate startDate, LocalDate endDate, @Nullable String tenantId) {
        String sql = tenantId == null ? """
                  SELECT COALESCE(SUM(rental_count), 0)
                    FROM usage_daily
                   WHERE use_date BETWEEN :startDate AND :endDate
                  """ : """
                  SELECT COALESCE(SUM(rental_count), 0)
                    FROM usage_daily
                   WHERE tenant_id = :tenantId
                     AND use_date BETWEEN :startDate AND :endDate
                  """;

        JdbcClient.StatementSpec spec =
                jdbc.sql(sql).param("startDate", Date.valueOf(startDate)).param("endDate", Date.valueOf(endDate));
        if (tenantId != null) {
            spec = spec.param("tenantId", tenantId);
        }
        return spec.query(Long.class).single();
    }

    @Override
    public boolean hasPurgedUniqueUsers(LocalDate startDate, LocalDate endDate, @Nullable String tenantId) {
        String sql = tenantId == null ? """
                  SELECT EXISTS (
                      SELECT 1
                        FROM usage_daily
                       WHERE use_date BETWEEN :startDate AND :endDate
                         AND unique_users IS NULL
                  )
                  """ : """
                  SELECT EXISTS (
                      SELECT 1
                        FROM usage_daily
                       WHERE tenant_id = :tenantId
                         AND use_date BETWEEN :startDate AND :endDate
                         AND unique_users IS NULL
                  )
                  """;

        JdbcClient.StatementSpec spec =
                jdbc.sql(sql).param("startDate", Date.valueOf(startDate)).param("endDate", Date.valueOf(endDate));
        if (tenantId != null) {
            spec = spec.param("tenantId", tenantId);
        }
        return Boolean.TRUE.equals(spec.query(Boolean.class).single());
    }

    @Override
    public long countDistinctUsers(LocalDate startDate, LocalDate endDate, @Nullable String tenantId) {
        String sql = tenantId == null ? """
                  SELECT COUNT(DISTINCT anon_key)
                    FROM daily_user
                   WHERE use_date BETWEEN :startDate AND :endDate
                  """ : """
                  SELECT COUNT(DISTINCT anon_key)
                    FROM daily_user
                   WHERE tenant_id = :tenantId
                     AND use_date BETWEEN :startDate AND :endDate
                  """;

        JdbcClient.StatementSpec spec =
                jdbc.sql(sql).param("startDate", Date.valueOf(startDate)).param("endDate", Date.valueOf(endDate));
        if (tenantId != null) {
            spec = spec.param("tenantId", tenantId);
        }
        return spec.query(Long.class).single();
    }

    @Override
    public Map<String, Long> countDistinctUsersByTenant(LocalDate startDate, LocalDate endDate) {
        return jdbc.sql("""
                SELECT tenant_id, COUNT(DISTINCT anon_key) AS cnt
                  FROM daily_user
                 WHERE use_date BETWEEN :startDate AND :endDate
                 GROUP BY tenant_id
                """)
                .param("startDate", Date.valueOf(startDate))
                .param("endDate", Date.valueOf(endDate))
                .query(rs -> {
                    Map<String, Long> counts = new HashMap<>();
                    while (rs.next()) {
                        counts.put(rs.getString("tenant_id"), rs.getLong("cnt"));
                    }
                    return counts;
                });
    }

    @Override
    public Map<LocalDate, Long> countDistinctUsersByBucket(
            LocalDate startDate, LocalDate endDate, UsageUnit unit, @Nullable String tenantId) {
        String bucketExpr = switch (unit) {
            case DAY -> "use_date";
            case WEEK -> "date_trunc('week', use_date::timestamp)::date";
            case MONTH -> "date_trunc('month', use_date::timestamp)::date";
        };
        String whereTenant = tenantId == null ? "" : " AND tenant_id = :tenantId";
        String sql = """
                SELECT %s AS bucket_key, COUNT(DISTINCT anon_key) AS cnt
                  FROM daily_user
                 WHERE use_date BETWEEN :startDate AND :endDate%s
                 GROUP BY 1
                """.formatted(bucketExpr, whereTenant);

        JdbcClient.StatementSpec spec =
                jdbc.sql(sql).param("startDate", Date.valueOf(startDate)).param("endDate", Date.valueOf(endDate));
        if (tenantId != null) {
            spec = spec.param("tenantId", tenantId);
        }
        return spec.query(rs -> {
            Map<LocalDate, Long> counts = new HashMap<>();
            while (rs.next()) {
                counts.put(rs.getDate("bucket_key").toLocalDate(), rs.getLong("cnt"));
            }
            return counts;
        });
    }
}
