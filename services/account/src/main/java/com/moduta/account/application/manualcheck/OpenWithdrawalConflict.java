package com.moduta.account.application.manualcheck;

import static com.moduta.account.application.staff.StaffContacts.requestId;
import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.staff.StaffAccess;
import com.moduta.account.application.staff.StaffActor;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-ACC-31 수동 확인 건 조회·배정 A1. ROOT가 경보를 받은 확정 요청만 연다. */
@Service
@RequiredArgsConstructor
public class OpenWithdrawalConflict {
    private final StaffAccess access;
    private final JdbcClient jdbc;
    private final DatabaseTime time;
    private final BusinessNumbers numbers;
    private final ManualCheckAudit audit;

    public record Result(
            String result,
            String manualCheckId,
            String kind,
            String status,
            String originRequestId,
            @Nullable String assigneeAccountId,
            long assignSeq,
            OffsetDateTime openedAt) {}

    @Transactional
    public Result execute(StaffActor actor, String withdrawalRequestId, String note) {
        access.require(actor, "ROOT");
        String origin = requestId(withdrawalRequestId);
        String memo = ManualCheckReason.validate(note);
        // 같은 요청의 등록을 직렬화한다. 닫힌 건은 이전 메모와 배정을 그대로 보존한다.
        String status = jdbc.sql("SELECT status FROM withdrawal_request WHERE withdrawal_id=? FOR UPDATE")
                .param(origin)
                .query(String.class)
                .optional()
                .orElseThrow(ACC_WITHDRAWAL_NOT_FOUND::failure);
        if (!status.equals("CONFIRMED")) throw ACC_WITHDRAWAL_NOT_CONFIRMED.failure();
        var existing = jdbc.sql("""
            SELECT manual_check_id,assignee_id,assign_seq,opened_at FROM manual_check
            WHERE kind='WITHDRAWAL_CONFLICT' AND withdrawal_id=? AND status='OPEN' FOR UPDATE
            """)
                .param(origin)
                .query((r, n) -> new Result(
                        "ALREADY_OPEN",
                        r.getString("manual_check_id"),
                        "WITHDRAWAL_CONFLICT",
                        "OPEN",
                        origin,
                        r.getString("assignee_id"),
                        r.getLong("assign_seq"),
                        ManualCheckSummary.time(r.getTimestamp("opened_at"))))
                .optional();
        if (existing.isPresent()) return existing.get();

        String id = numbers.next();
        var now = time.now();
        jdbc.sql("""
            INSERT INTO manual_check(manual_check_id,kind,withdrawal_id,note,opened_by,opened_at)
            VALUES (?,'WITHDRAWAL_CONFLICT',?,?,?,?)
            """).params(id, origin, memo, actor.id(), Timestamp.from(now)).update();
        audit.record(actor, "MANUAL_CHECK_OPENED", id, null, null, memo, now);
        return new Result(
                "CREATED", id, "WITHDRAWAL_CONFLICT", "OPEN", origin, null, 0, now.atOffset(ZoneOffset.ofHours(9)));
    }
}
