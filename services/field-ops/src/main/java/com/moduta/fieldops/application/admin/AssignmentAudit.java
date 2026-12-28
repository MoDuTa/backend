package com.moduta.fieldops.application.admin;

import com.moduta.common.core.log.LogContext;
import com.moduta.fieldops.application.admin.dto.AdminResult.*;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** F-FOP-01·02·04 변경 전후 값과 요청 추적 번호를 업무와 함께 기록한다. */
@Component
@RequiredArgsConstructor
class AssignmentAudit {
    private final JdbcClient jdbc;
    private final JsonMapper json;

    void record(String actor, String type, String id, @Nullable Object before, Object after) {
        jdbc.sql("""
                insert into assignment_audit(request_id,operator_id,target_type,target_id,before_value,after_value)
                values (?,?,?,?,?::jsonb,?::jsonb)
                """)
                .params(
                        Objects.requireNonNull(LogContext.requestId()),
                        actor,
                        type,
                        id,
                        before == null ? "null" : json.writeValueAsString(before),
                        json.writeValueAsString(after))
                .update();
    }
}
