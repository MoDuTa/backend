package com.moduta.tenant.application.tenant;

import static com.moduta.tenant.domain.TenantError.*;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-TNT-08 지자체 작업 이력 조회 */
@Service
@RequiredArgsConstructor
public class ListTenantHistory {
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private static final String HISTORY = """
 SELECT jsonb_build_object('historyId',history_id,'operationType',operation_type,'actorRole',actor_role,'actorId',actor_id,
 'requestId',request_id,'reservationNo',reservation_no,'jobId',job_id,'changeNo',change_no,'infoChangeNo',info_change_no,
 'reason',reason,'documentNo',document_no,'receivedOn',received_on,'beforeValue',before_value,'afterValue',after_value,'createdAt',created_at,
 'changes',coalesce((SELECT jsonb_agg(jsonb_build_object('fieldCode',field_code,'oldValue',old_value,'newValue',new_value) ORDER BY field_code)
 FROM operation_change_detail d WHERE d.history_id=h.history_id),'[]'::jsonb))::text
 FROM operation_history h WHERE tenant_id=? AND history_id<? ORDER BY history_id DESC LIMIT ?
 """;

    public List<JsonNode> execute(String id, long after, int size) {
        if (!jdbc.sql("SELECT EXISTS(SELECT FROM tenant WHERE tenant_id=?)")
                .param(id)
                .query(Boolean.class)
                .single()) throw TNT_TENANT_NOT_FOUND.failure();
        return jdbc.sql(HISTORY)
                .params(id, after, size + 1)
                .query((r, n) -> json.readTree(r.getString(1)))
                .list();
    }
}
