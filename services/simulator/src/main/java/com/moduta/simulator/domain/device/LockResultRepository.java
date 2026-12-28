package com.moduta.simulator.domain.device;

import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 가상 단말의 마지막 잠금 결과(ERD 3.7). */
@Repository
@RequiredArgsConstructor
public class LockResultRepository {

    private final JdbcClient jdbc;

    public @Nullable LockResult find(String deviceId) {
        return jdbc.sql("""
                SELECT rental_id, verify_key_enc, signed_body, signature FROM lock_result WHERE device_id = :deviceId
                """)
                .param("deviceId", deviceId)
                .query((rs, row) -> new LockResult(
                        rs.getString("rental_id"),
                        rs.getBytes("verify_key_enc"),
                        new SignedValue(rs.getBytes("signed_body"), rs.getBytes("signature"))))
                .optional()
                .orElse(null);
    }
}
