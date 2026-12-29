package com.moduta.account.config;

import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** F-ACC-08 시민 내 정보 조회. 지자체별로 표시를 승인한 기존 기관명. */
@ConfigurationProperties("moduta.account.migration")
public record MigrationAgencies(@Nullable List<Agency> agencies) {
    public record Agency(String tenantId, String legacyOrgId, String orgName) {}

    public @Nullable String name(String tenant, String org) {
        String name = null;
        if (agencies == null) return null;
        for (var agency : agencies) {
            if (!tenant.equals(agency.tenantId()) || !org.equals(agency.legacyOrgId())) continue;
            if (name != null || agency.orgName() == null || agency.orgName().isBlank()) return null;
            name = agency.orgName();
        }
        return name;
    }
}
