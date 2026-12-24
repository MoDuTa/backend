package com.moduta.tenant.application.tenant;

import com.moduta.tenant.application.tenant.dto.*;
import com.moduta.tenant.domain.tenant.TenantQueries;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** F-TNT-10 지자체 선택 목록·지도용 목록 */
@Service
@RequiredArgsConstructor
public class ListTenantOptions {
    public enum Purpose {
        SELECT,
        MAP
    }

    private final TenantQueries queries;
    private final TenantQueryMapper mapper;

    public List<TenantOptionResult> execute(Purpose purpose) {
        return queries.options(purpose == Purpose.MAP).stream()
                .map(mapper::option)
                .toList();
    }
}
