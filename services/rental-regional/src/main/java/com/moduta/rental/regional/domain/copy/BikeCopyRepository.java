package com.moduta.rental.regional.domain.copy;

import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 자전거 사본(ERD 3.10). */
@Repository
@RequiredArgsConstructor
public class BikeCopyRepository {

    private final JdbcClient jdbc;

    /** 처음 받은 자전거면 넣는다. 다른 pod가 같은 자전거를 넣는 중이면 끝나기를 기다린다. */
    public int insertIfAbsent(BikeSnapshot bike) {
        return bind("""
                INSERT INTO bike_copy
                    (bike_no, bike_version, operation_status, current_public_key, previous_public_key, previous_key_expires_at)
                VALUES (:bikeNo, :version, :status, :currentKey, :previousKey, :previousKeyExpiresAt)
                ON CONFLICT (bike_no) DO NOTHING
                """, bike).update();
    }

    /**
     * 이미 있는 사본을 잠그고 읽는다.
     *
     * <p>{@code FOR UPDATE}로 잠그면 이용 정보를 먼저 잠근 기능이 이 자전거를 외래 키로 가리키는 행을 넣을 때 서로 기다린다.
     */
    public BikeCopy getForUpdate(String bikeNo) {
        return findForUpdate(bikeNo).orElseThrow();
    }

    /** 사본을 잠그고 읽는다. 사본에 없는 자전거면 비어 있다. 잠그는 방식은 {@link #getForUpdate}와 같다. */
    public Optional<BikeCopy> findForUpdate(String bikeNo) {
        return find(bikeNo, "FOR NO KEY UPDATE");
    }

    /** 사본을 잠그지 않고 읽는다. 사본에 없는 자전거면 비어 있다. */
    public Optional<BikeCopy> find(String bikeNo) {
        return find(bikeNo, "");
    }

    private Optional<BikeCopy> find(String bikeNo, String lock) {
        return jdbc.sql("""
                SELECT bike_version, operation_status, current_public_key IS NOT NULL AS has_public_key
                FROM bike_copy WHERE bike_no = :bikeNo
                """ + lock)
                .param("bikeNo", bikeNo)
                .query((rs, row) -> new BikeCopy(
                        rs.getLong("bike_version"),
                        OperationStatus.valueOf(rs.getString("operation_status")),
                        rs.getBoolean("has_public_key")))
                .optional();
    }

    /** 키를 비워 보냈으면 사본의 키도 지운다(D-RNT-105). */
    public int updateIfNewer(BikeSnapshot bike) {
        return bind("""
                UPDATE bike_copy
                SET bike_version = :version, operation_status = :status, current_public_key = :currentKey,
                    previous_public_key = :previousKey, previous_key_expires_at = :previousKeyExpiresAt
                WHERE bike_no = :bikeNo AND bike_version < :version
                """, bike).update();
    }

    /**
     * 단말 공개키가 이 자전거의 키인지 본다.
     *
     * @param now 이전 키의 만료를 판정할 DB 시각
     * @return 사본에 없는 자전거면 비어 있다
     */
    public Optional<DeviceKeyMatch> matchKey(String bikeNo, byte[] deviceKey, OffsetDateTime now) {
        return jdbc.sql("""
                SELECT CASE WHEN current_public_key = :deviceKey THEN 'CURRENT'
                            WHEN previous_public_key = :deviceKey AND previous_key_expires_at > :now THEN 'PREVIOUS'
                            WHEN previous_public_key = :deviceKey THEN 'EXPIRED'
                            ELSE 'UNKNOWN' END
                FROM bike_copy WHERE bike_no = :bikeNo
                """)
                .param("bikeNo", bikeNo)
                .param("deviceKey", deviceKey)
                .param("now", now)
                .query((rs, row) -> DeviceKeyMatch.valueOf(rs.getString(1)))
                .optional();
    }

    /** 지금 이 자전거에 달린 단말의 키인지. 잠그지 않으므로 사건의 앞뒤를 정할 때만 쓴다. */
    public boolean isCurrentKey(String bikeNo, byte[] deviceKey) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM bike_copy WHERE bike_no = :bikeNo AND current_public_key = :deviceKey)
                """)
                .param("bikeNo", bikeNo)
                .param("deviceKey", deviceKey)
                .query(Boolean.class)
                .single();
    }

    /**
     * 지금 이 자전거에 달린 단말의 키면 사본을 잠그고 참을 돌려준다.
     *
     * <p>잠그지 않으면 판정한 뒤에 단말이 교체돼, 새 단말이 남긴 값을 앞 단말의 값으로 덮을 수 있다. 사본 갱신(F-RNT-26)은 이 잠금이 풀릴 때까지 기다린다.
     */
    public boolean lockIfCurrentKey(String bikeNo, byte[] deviceKey) {
        return jdbc.sql("""
                SELECT bike_no FROM bike_copy WHERE bike_no = :bikeNo AND current_public_key = :deviceKey
                FOR NO KEY UPDATE
                """)
                .param("bikeNo", bikeNo)
                .param("deviceKey", deviceKey)
                .query(String.class)
                .optional()
                .isPresent();
    }

    /**
     * 앱이 단말 서명을 확인할 공개키(Base64). 현재 키를 앞에 두고, 단말을 교체하는 중이면 만료 전인 이전 키를 더한다.
     *
     * @return 등록된 단말이 없으면 비어 있다
     */
    public List<String> findPublicKeys(String bikeNo, OffsetDateTime now) {
        return jdbc.sql("""
                SELECT encode(k.public_key, 'base64')
                FROM bike_copy c
                CROSS JOIN LATERAL (VALUES
                    (1, c.current_public_key),
                    (2, CASE WHEN c.previous_key_expires_at > :now THEN c.previous_public_key END)) k (rank, public_key)
                WHERE c.bike_no = :bikeNo AND k.public_key IS NOT NULL
                ORDER BY k.rank
                """)
                .param("bikeNo", bikeNo)
                .param("now", now)
                .query(String.class)
                .list();
    }

    /** 사본에 있는 자전거인지. 운영 상태는 보지 않는다. */
    public boolean exists(String bikeNo) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM bike_copy WHERE bike_no = :bikeNo)")
                .param("bikeNo", bikeNo)
                .query(Boolean.class)
                .single();
    }

    /** 사본에 있는 모든 자전거의 버전 */
    public Map<String, Long> findVersions() {
        Map<String, Long> versions = new HashMap<>();
        jdbc.sql("SELECT bike_no, bike_version FROM bike_copy").query(rs -> {
            versions.put(rs.getString("bike_no"), rs.getLong("bike_version"));
        });
        return versions;
    }

    private JdbcClient.StatementSpec bind(String sql, BikeSnapshot bike) {
        return jdbc.sql(sql)
                .param("bikeNo", bike.bikeNo())
                .param("version", bike.version())
                .param("status", bike.operationStatus().name())
                .param("currentKey", decode(bike.currentPublicKey()))
                .param("previousKey", decode(bike.previousPublicKey()))
                .param("previousKeyExpiresAt", bike.previousKeyExpiresAt());
    }

    private static byte @Nullable [] decode(@Nullable String key) {
        return key == null ? null : Base64.getDecoder().decode(key);
    }
}
