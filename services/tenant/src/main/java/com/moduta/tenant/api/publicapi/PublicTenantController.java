package com.moduta.tenant.api.publicapi;

import com.moduta.common.core.response.PageResponse;
import com.moduta.tenant.api.publicapi.dto.TenantOptionResponse;
import com.moduta.tenant.api.publicapi.mapper.PublicTenantApiMapper;
import com.moduta.tenant.application.tenant.ListTenantOptions;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** F-TNT-10 지자체 선택 목록·지도용 목록 */
@RestController
@RequiredArgsConstructor
public class PublicTenantController {
    private final ListTenantOptions list;
    private final PublicTenantApiMapper mapper;
    // API-TNT-01 선택용·지도용 목록
    @GetMapping("/tenant/tenants")
    public PageResponse<TenantOptionResponse> listTenants(@RequestParam ListTenantOptions.Purpose purpose) {
        var rows = list.execute(purpose).stream().map(mapper::toResponse).toList();
        return PageResponse.of(rows, null, rows.size());
    }
}
