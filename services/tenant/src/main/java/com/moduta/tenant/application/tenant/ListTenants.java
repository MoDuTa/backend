package com.moduta.tenant.application.tenant;

import com.moduta.common.core.response.PageSlice;
import com.moduta.tenant.application.tenant.dto.*;
import com.moduta.tenant.domain.tenant.TenantQueries;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** F-TNT-08 지자체 목록·상세(관리자). 중앙 관리자의 지자체 번호순 조회. */
@Service
@RequiredArgsConstructor
public class ListTenants {
    private final TenantQueries queries;
    private final TenantQueryMapper mapper;

    public PageSlice<TenantSummaryResult, String> execute(ListTenantsCommand c) {
        return queries.summaries(mapper.search(c)).map(mapper::summary);
    }
}
