package com.moduta.tenant.application.tenant;

import static com.moduta.tenant.domain.TenantError.*;

import com.moduta.tenant.application.tenant.dto.*;
import com.moduta.tenant.domain.tenant.TenantQueries;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** F-TNT-15 지자체 기본 정보 목록 조회 */
@Service
@RequiredArgsConstructor
public class ListTenantInfo {
    private final TenantQueries queries;
    private final TenantQueryMapper mapper;
    private final Clock clock;

    public TenantInfoListResult execute(@Nullable String stationTenant) {
        var rows = queries.information(stationTenant).stream().map(mapper::info).toList();
        if (stationTenant != null && rows.isEmpty()) throw TNT_TENANT_SCOPE_DENIED.failure();
        return TenantInfoListResult.builder()
                .tenants(rows)
                .totalCount(rows.size())
                .checkedAt(clock.instant())
                .build();
    }
}
