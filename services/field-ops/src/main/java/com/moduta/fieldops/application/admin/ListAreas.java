package com.moduta.fieldops.application.admin;

import com.moduta.fieldops.application.admin.dto.AdminResult.*;
import com.moduta.fieldops.application.port.AreaSource;
import java.util.HashMap;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** F-FOP-01 권역 화면은 대여소가 없는 행정동도 포함한다. */
@Service
@RequiredArgsConstructor
public class ListAreas {
    private final AreaSource source;
    private final JdbcClient jdbc;

    private record Owner(String regionCode, String districtCode, String centerId, String regionLevel) {}

    public List<Area> execute(@Nullable Boolean active) {
        var table = source.read();
        var owners = new HashMap<String, Owner>();
        for (var owner : jdbc.sql("select region_code,district_code,center_id,region_level from center_region")
                .query(Owner.class)
                .list()) {
            owners.put(owner.districtCode() + owner.regionCode(), owner);
        }
        return table.rows().stream()
                .filter(r -> active == null || active == r.active())
                .map(r -> {
                    String district = r.districtCode();
                    var owner = owners.get(district + district);
                    if (owner == null) owner = owners.get(district + r.adminDongCode());
                    return new Area(
                            district,
                            r.districtName(),
                            r.adminDongCode(),
                            r.adminDongName(),
                            r.active(),
                            owner == null ? null : owner.centerId(),
                            owner == null ? null : owner.regionLevel());
                })
                .toList();
    }
}
