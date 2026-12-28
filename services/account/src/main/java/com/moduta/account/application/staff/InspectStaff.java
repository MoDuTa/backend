package com.moduta.account.application.staff;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.PersonalData;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-ACC-12 관리자 계정 조회, F-ACC-15 배송기사 계정 조회의 상세와 마지막 중지 결과. */
@Service
@RequiredArgsConstructor
public class InspectStaff {
    private final StaffAccess access;
    private final StaffEvents events;
    private final JdbcClient jdbc;
    private final PersonalData data;

    // 현재 중지와 마지막 요청이 같은 시점의 계정 상태를 가리켜야 한다.
    private static final String STOP_FIELDS = """
            , d.stop_id, d.status AS stop_status, d.created_at AS requested_at, d.confirmed_reason, d.result_reason, d.load_count,
              (SELECT s.stop_id FROM driver_stop_request s
                 WHERE s.tenant_id=a.tenant_id AND s.driver_id=a.account_id
                   AND s.status='CONFIRMED' AND s.resumed_at IS NULL) AS current_stop
            """;
    private static final String LAST_STOP = """
            LEFT JOIN LATERAL (
                SELECT stop_id, status, created_at, confirmed_reason, result_reason, load_count
                FROM driver_stop_request
                WHERE tenant_id=a.tenant_id AND driver_id=a.account_id
                ORDER BY created_at DESC, stop_id DESC LIMIT 1
            ) d ON true
            """;

    @Transactional
    public StaffRow execute(StaffActor actor, StaffScope scope, String accountId) {
        scope.verify(access, actor);
        boolean driver = scope == StaffScope.DRIVERS;
        String sql = StaffRow.SELECT + (driver ? STOP_FIELDS : "") + StaffRow.FROM
                + (driver ? LAST_STOP : "") + " WHERE a.account_id=:id AND a.role_code IN (:roles)"
                + (actor.tenantId() == null ? "" : " AND a.tenant_id=:tenant");
        var query =
                jdbc.sql(sql).param("id", StaffContacts.requestId(accountId)).param("roles", scope.targets(actor));
        if (actor.tenantId() != null) query.param("tenant", actor.tenantId());
        var row = query.query((r, n) -> StaffRow.read(r, data, StaffRow.name(r, data), true))
                .optional()
                .orElseThrow(ACC_ACCOUNT_NOT_FOUND::failure);
        events.lookup(actor, row.accountId(), row.tenantId());
        return row;
    }
}
