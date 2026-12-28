package com.moduta.simulator.domain.serverkey;

import java.sql.Array;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 단말 공통 설정(ERD 3.13). */
@Repository
@RequiredArgsConstructor
public class ServerKeyRepository {

    private final JdbcClient jdbc;

    /** 그 지자체의 키를 받은 값으로 모두 바꾼다. 동시에 온 요청은 차례로 처리해 두 목록이 섞이지 않게 한다. */
    public void replace(ServerKeySet keys, String operatorId) {
        jdbc.sql("LOCK TABLE server_key IN SHARE ROW EXCLUSIVE MODE").update();
        String[] signKeyIds = keys.getSignKeys().keySet().toArray(String[]::new);
        jdbc.sql("""
                DELETE FROM server_key
                WHERE tenant_id = :tenantId AND key_use = 'SIGN' AND key_id <> ALL(CAST(:signKeyIds AS text[]))
                """)
                .param("tenantId", keys.getTenantId())
                .param("signKeyIds", signKeyIds)
                .update();
        jdbc.sql("""
                INSERT INTO server_key (tenant_id, key_use, key_id, public_key, registered_by)
                SELECT :tenantId, 'SIGN', k.key_id, k.public_key, :operatorId
                FROM unnest(CAST(:signKeyIds AS text[]), CAST(:signKeys AS bytea[])) AS k(key_id, public_key)
                UNION ALL
                SELECT :tenantId, 'SEAL', 'SEAL', :sealKey, :operatorId
                ON CONFLICT (tenant_id, key_use, key_id) DO UPDATE
                SET public_key = EXCLUDED.public_key, registered_by = EXCLUDED.registered_by
                """)
                .param("tenantId", keys.getTenantId())
                .param("signKeyIds", signKeyIds)
                .param("signKeys", keys.getSignKeys().values().toArray(byte[][]::new))
                .param("sealKey", keys.getSealKey())
                .param("operatorId", operatorId)
                .update();
    }

    /** 그 지자체에 등록된 키 ID의 서명 공개키. 없으면 null(F-SIM-07 E1, F-SIM-08 E1) */
    public byte @Nullable [] findSignKey(String tenantId, String keyId) {
        return findKey(tenantId, "SIGN", keyId);
    }

    /** 그 지자체의 봉인 공개키. 서명 키와 함께 저장하므로 서명 키가 있으면 있다. */
    public byte @Nullable [] findSealKey(String tenantId) {
        return findKey(tenantId, "SEAL", "SEAL");
    }

    private byte @Nullable [] findKey(String tenantId, String keyUse, String keyId) {
        return jdbc.sql("""
                SELECT public_key FROM server_key WHERE tenant_id = :tenantId AND key_use = :keyUse AND key_id = :keyId
                """)
                .param("tenantId", tenantId)
                .param("keyUse", keyUse)
                .param("keyId", keyId)
                .query((rs, row) -> rs.getBytes("public_key"))
                .optional()
                .orElse(null);
    }

    /** 키가 저장된 지자체마다 하나. 지자체 번호 순서다. */
    public List<ServerKeyStatus> findAll() {
        return jdbc.sql("""
                SELECT tenant_id,
                       array_remove(array_agg(CASE WHEN key_use = 'SIGN' THEN key_id END ORDER BY key_id), NULL) AS sign_key_ids,
                       bool_or(key_use = 'SEAL') AS has_seal_key
                FROM server_key
                GROUP BY tenant_id
                ORDER BY tenant_id
                """)
                .query((rs, row) -> {
                    Array ids = rs.getArray("sign_key_ids");
                    return new ServerKeyStatus(
                            rs.getString("tenant_id"),
                            List.of((String[]) ids.getArray()),
                            rs.getBoolean("has_seal_key"));
                })
                .list();
    }
}
