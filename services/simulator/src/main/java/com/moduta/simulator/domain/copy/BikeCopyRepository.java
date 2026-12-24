package com.moduta.simulator.domain.copy;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 자전거 자산 사본(ERD 3.9). */
@Repository
@RequiredArgsConstructor
public class BikeCopyRepository {

    private final JdbcClient jdbc;

    private record Stored(@Nullable String fingerprint, long version) {}

    /**
     * 더 큰 버전일 때만 사본을 바꾼다.
     *
     * @return 연결을 다시 맞출 지문. 바뀌기 전과 새 지문이고, 지문이 그대로거나 버전이 크지 않으면 비어 있다
     */
    public Set<String> applyIfNewer(BikeSnapshot bike) {
        int inserted = jdbc.sql("""
                INSERT INTO bike_copy (bike_no, tenant_id, key_fingerprint, bike_version)
                VALUES (:bikeNo, :tenantId, :fingerprint, :version)
                ON CONFLICT (bike_no) DO NOTHING
                """)
                .param("bikeNo", bike.bikeNo())
                .param("tenantId", bike.tenantId())
                .param("fingerprint", bike.keyFingerprint())
                .param("version", bike.version())
                .update();
        @Nullable String before = null;
        if (inserted == 0) {
            // 바뀌기 전 지문은 행을 잡고 읽는다. 그냥 읽으면 함께 온 다른 버전이 바꾼 지문을 놓친다
            Optional<Stored> stored = jdbc.sql(
                            "SELECT key_fingerprint, bike_version FROM bike_copy WHERE bike_no = :bikeNo FOR UPDATE")
                    .param("bikeNo", bike.bikeNo())
                    .query((rs, row) -> new Stored(rs.getString("key_fingerprint"), rs.getLong("bike_version")))
                    .optional();
            if (stored.isEmpty() || stored.get().version() >= bike.version()) {
                return Set.of();
            }
            before = stored.get().fingerprint();
            jdbc.sql("""
                    UPDATE bike_copy SET key_fingerprint = :fingerprint, bike_version = :version
                    WHERE bike_no = :bikeNo
                    """)
                    .param("fingerprint", bike.keyFingerprint())
                    .param("version", bike.version())
                    .param("bikeNo", bike.bikeNo())
                    .update();
        }
        if (Objects.equals(before, bike.keyFingerprint())) {
            return Set.of();
        }
        Set<String> changed = new LinkedHashSet<>();
        if (before != null) {
            changed.add(before);
        }
        if (bike.keyFingerprint() != null) {
            changed.add(bike.keyFingerprint());
        }
        return Set.copyOf(changed);
    }

    /** 키를 적재하는 동안 자전거 사본을 바꾸지 못하게 한다. 겹치면 서로의 결과를 보지 못해 연결이 빠진다(D-SIM-38). */
    public void lockAgainstChanges() {
        jdbc.sql("LOCK TABLE bike_copy IN SHARE ROW EXCLUSIVE MODE").update();
    }

    /** 사본에 있는 자전거의 버전 */
    public Map<String, Long> findVersions(Collection<String> bikeNos) {
        Map<String, Long> versions = new HashMap<>();
        jdbc.sql("SELECT bike_no, bike_version FROM bike_copy WHERE bike_no = ANY(:bikeNos)")
                .param("bikeNos", bikeNos.toArray(String[]::new))
                .query(rs -> {
                    versions.put(rs.getString("bike_no"), rs.getLong("bike_version"));
                });
        return versions;
    }
}
