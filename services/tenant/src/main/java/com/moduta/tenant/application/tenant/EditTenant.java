package com.moduta.tenant.application.tenant;

import static com.moduta.tenant.domain.TenantError.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** F-TNT-07 지자체 정보 수정 */
@Service
@RequiredArgsConstructor
public class EditTenant {
    private final JdbcClient jdbc;
    private final TenantRegistration registry;
    private final TenantEvents events;
    private final JsonMapper json;

    public record Result(
            boolean isChanged,
            String tenantId,
            String tenantName,
            String officialCode,
            TenantRegistration.Bounds mapBounds,
            long version,
            long infoChangeNo) {}

    record Change(String field, Object before, Object after) {}

    @Transactional
    public Result execute(String id, TenantRegistration.Form c, String actor) {
        TenantRegistration.id(id);
        c.validate(true);
        registry.lock();
        var prev = jdbc.sql("SELECT * FROM tenant WHERE tenant_id=? FOR UPDATE")
                .param(id)
                .query((r, n) -> {
                    if (r.getLong("version") != c.expectedVersion()) throw TNT_VERSION_CONFLICT.failure();
                    if ("ENDED".equals(r.getString("operation_status"))) throw TNT_STATUS_NOT_ALLOWED.failure();
                    return new Result(
                            false,
                            id,
                            r.getString("tenant_name"),
                            r.getString("official_code"),
                            new TenantRegistration.Bounds(
                                    r.getBigDecimal("south_latitude"),
                                    r.getBigDecimal("west_longitude"),
                                    r.getBigDecimal("north_latitude"),
                                    r.getBigDecimal("east_longitude")),
                            r.getLong("version"),
                            r.getLong("info_change_no"));
                })
                .optional()
                .orElseThrow(TNT_TENANT_NOT_FOUND::failure);
        var name = Objects.requireNonNullElse(c.tenantName(), prev.tenantName());
        var code = Objects.requireNonNullElse(c.officialCode(), prev.officialCode());
        var b = Objects.requireNonNullElse(c.mapBounds(), prev.mapBounds());
        List<Change> changes = new ArrayList<>();
        if (!name.equals(prev.tenantName())) changes.add(new Change("NAME", prev.tenantName(), name));
        if (!code.equals(prev.officialCode())) changes.add(new Change("OFFICIAL_CODE", prev.officialCode(), code));
        if (!b.same(prev.mapBounds())) changes.add(new Change("MAP_BOUNDS", prev.mapBounds(), b));
        if (changes.isEmpty()) return prev;
        if (!name.equals(prev.tenantName()) || !code.equals(prev.officialCode()))
            registry.verify(new TenantRegistration.Search(name, code, id), c.confirmedPastTenantIds());
        long info = prev.infoChangeNo() + 1;
        jdbc.sql(
                        "UPDATE tenant SET tenant_name=?,official_code=?,south_latitude=?,west_longitude=?,north_latitude=?,east_longitude=?,version=version+1,info_change_no=? WHERE tenant_id=?")
                .params(
                        name,
                        code,
                        b.southLatitude(),
                        b.westLongitude(),
                        b.northLatitude(),
                        b.eastLongitude(),
                        info,
                        id)
                .update();
        var history = jdbc.sql(
                        "INSERT INTO operation_history(tenant_id,operation_type,actor_role,actor_id,info_change_no,document_no,received_on,reason) VALUES (?,'EDIT','CENTRAL_MASTER',?,?,?,?,?) RETURNING history_id")
                .params(id, actor, info, c.documentNo(), c.receivedOn(), c.reason())
                .query(Long.class)
                .single();
        for (var change : changes)
            jdbc.sql(
                            "INSERT INTO operation_change_detail(history_id,tenant_id,field_code,old_value,new_value) VALUES (?,?,?,?::jsonb,?::jsonb)")
                    .params(
                            history,
                            id,
                            change.field(),
                            json.writeValueAsString(change.before()),
                            json.writeValueAsString(change.after()))
                    .update();
        events.edit(new TenantEvents.Edit(
                id, name, info, changes.stream().map(Change::field).toList()));
        return new Result(true, id, name, code, b, prev.version() + 1, info);
    }
}
