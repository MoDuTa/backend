package com.moduta.account.application.manualcheck;

import static com.moduta.account.application.manualcheck.ManualCheckSummary.*;
import static com.moduta.account.application.staff.StaffContacts.requestId;
import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.staff.StaffAccess;
import com.moduta.account.application.staff.StaffActor;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-ACC-31 수동 확인 건 조회·배정. 원 요청과 현재 배정을 같은 시점에 조회한다. */
@Service
@RequiredArgsConstructor
public class InspectManualCheck {
    private final StaffAccess access;
    private final JdbcClient jdbc;

    public record Detail(
            ManualCheckSummary summary,
            String subjectAccountId,
            String originStatus,
            OffsetDateTime originAcceptedAt,
            @Nullable OffsetDateTime originConfirmedAt,
            @Nullable String rentalLock,
            @Nullable String billingLock,
            int autoCheckCount,
            @Nullable String note,
            @Nullable OffsetDateTime assignedAt) {
        @Override
        public String toString() {
            return "Detail[redacted]";
        }
    }

    @Transactional
    public Detail execute(StaffActor actor, String id) {
        access.require(actor, "ROOT", "ACCOUNT_OPERATOR");
        return jdbc.sql(SELECT + """
            ,m.assigned_at,m.note,coalesce(w.account_id,d.driver_id) AS subject_id,
             coalesce(w.status,d.status) AS origin_status,coalesce(w.accepted_at,d.created_at) AS accepted_at,
             w.confirmed_at,w.rental_lock,w.billing_lock,
             CASE WHEN m.kind='WITHDRAWAL_CONFLICT' THEN 0 ELSE coalesce(w.check_count,d.check_count) END AS auto_count
            """ + FROM + """
            LEFT JOIN withdrawal_request w ON w.withdrawal_id=m.withdrawal_id
            LEFT JOIN driver_stop_request d ON d.stop_id=m.stop_id AND d.tenant_id=m.tenant_id
            WHERE m.manual_check_id=? AND (? OR m.assignee_id=?)
            """)
                .params(requestId(id), actor.role().equals("ROOT"), actor.id())
                .query((r, n) -> new Detail(
                        read(r),
                        r.getString("subject_id"),
                        r.getString("origin_status"),
                        time(r.getTimestamp("accepted_at")),
                        optionalTime(r.getTimestamp("confirmed_at")),
                        r.getString("rental_lock"),
                        r.getString("billing_lock"),
                        r.getInt("auto_count"),
                        r.getString("note"),
                        optionalTime(r.getTimestamp("assigned_at"))))
                .optional()
                .orElseThrow(ACC_MANUAL_CHECK_NOT_FOUND::failure);
    }
}
