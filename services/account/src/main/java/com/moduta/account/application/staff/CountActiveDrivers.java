package com.moduta.account.application.staff;

import static com.moduta.account.domain.AccountError.ACC_TENANT_NOT_FOUND;

import com.moduta.common.persistence.DatabaseTime;
import java.time.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** F-ACC-22 사용 중인 배송기사 수 제공. 발급 이력과 사용 인원을 한 시점에 읽는다. */
@Service
@RequiredArgsConstructor
public class CountActiveDrivers {
    private final JdbcClient jdbc;
    private final DatabaseTime time;

    public record Result(String tenantId, int activeDriverCount, OffsetDateTime countedAt) {}

    public Result execute(String tenant) {
        StaffScope.tenantId(tenant);
        int count =
                jdbc.sql("""
            SELECT count(*) FILTER (WHERE role_code='DRIVER' AND status='ACTIVE')
            FROM account WHERE tenant_id=? GROUP BY tenant_id
            """).param(tenant).query(Integer.class).optional().orElseThrow(ACC_TENANT_NOT_FOUND::failure);
        return new Result(tenant, count, time.now().atOffset(ZoneOffset.ofHours(9)));
    }
}
