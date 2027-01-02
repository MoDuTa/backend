package com.moduta.integration.application;

import java.time.OffsetDateTime;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/** F-ITG-09 계정 연결과 보류 변경 통지 반영. */
@lombok.extern.slf4j.Slf4j
@Service
@RequiredArgsConstructor
public class AccountLink {
    private final JdbcClient db;
    private final com.moduta.common.core.number.BusinessNumbers numbers;

    @Transactional
    public void execute(String type, JsonNode data) {
        String user = data.path("userId").asString("");
        if (user.isBlank() || !data.path("accountRequestIds").isArray()) throw new IllegalArgumentException("계정 연결 정보");
        Set<String> ids = new TreeSet<>();
        for (var value : data.path("accountRequestIds")) ids.add(value.asString());
        for (var id : ids) {
            if (type.startsWith("EV-ACC-")) {
                var state = db.sql(
                                "select status from transfer_request where request_id=? and purpose='ACCOUNT' for update")
                        .param(id)
                        .query(String.class)
                        .optional();
                if (state.isEmpty()) {
                    mismatch(id, type);
                    continue;
                }
                if (Set.of("UNKNOWN", "PROCESSING", "RETRY").contains(state.get()))
                    throw new IllegalStateException("계정 등록 결과 확정 후 통지 재처리");
            }
            if (type.equals("EV-ACC-13")) {
                String reason = data.path("holdReason").asString("");
                if (!Set.of("NAME_MISMATCH", "BIRTH_DATE_MISMATCH", "PHONE_INVALID")
                        .contains(reason)) throw new IllegalArgumentException("보류 사유");
                var changed = OffsetDateTime.parse(data.path("changedAt").asString());
                var origin = db.sql("""
 update member_origin o set account_hold_changed_at=? from transfer_request q where q.request_id=? and q.purpose='ACCOUNT'
 and q.origin_id=o.origin_id and o.user_id=? and o.terminated_at is null and o.is_first_login_pending
 and (o.account_hold_changed_at is null or o.account_hold_changed_at<?) returning o.origin_id
 """)
                        .params(changed, id, user, changed)
                        .query(String.class)
                        .optional();
                if (origin.isPresent()) {
                    if (data.path("changeType").asString("").equals("HELD"))
                        db.sql(
                                        "update migration_member set status='HELD',hold_reason=? where origin_id=? and status in ('KEEPING','STAGED','WAITING')")
                                .params("ITG_" + reason, origin.get())
                                .update();
                    else if (data.path("changeType").asString("").equals("RELEASED"))
                        db.sql(
                                        "update migration_member set hold_reason='ITG_ACCOUNT_DEFERRED' where origin_id=? and status='HELD' and hold_reason=?")
                                .params(origin.get(), "ITG_" + reason)
                                .update();
                    else throw new IllegalArgumentException("보류 변경");
                }
                continue;
            }
            if (!type.equals("EV-ACC-12") && !type.equals("RECHECK")) throw new IllegalArgumentException("통지 유형");
            var completed = OffsetDateTime.parse(data.path("completedAt").asString());
            String previous = data.path("previousUserId").asString("");
            var origin = db.sql("""
 update member_origin o set user_id=?,is_first_login_pending=false,first_login_completed_at=?,first_login_confirmed_at=clock_timestamp(),first_login_source=?
 from transfer_request q where q.request_id=? and q.purpose='ACCOUNT' and q.origin_id=o.origin_id and o.terminated_at is null
 and (q.status='STORED' or (q.status='HELD' and q.reason_code='ITG_PASS_REQUIRED'))
 and not exists(select from migration_member m where m.origin_id=o.origin_id and m.status='HELD' and m.hold_reason in ('ITG_NAME_MISMATCH','ITG_BIRTH_DATE_MISMATCH'))
 and ((o.user_id is null and ?='') or (o.is_first_login_pending and o.user_id=coalesce(nullif(?,''),?)))
 and not exists(select from transfer_request x where x.origin_id=o.origin_id and x.purpose='MEMBER_CLOSE' and x.status<>'REJECTED')
 and exists(select from tenant_state where singleton_id=1 and status<>'ENDED' and (service_opened_at is null or ?<member_deadline(o.origin_id,service_opened_at)))
 returning o.origin_id
 """)
                    .params(
                            user,
                            completed,
                            type.equals("RECHECK") ? "RECHECK" : "EVENT",
                            id,
                            previous,
                            previous,
                            user,
                            completed)
                    .query(String.class)
                    .optional();
            if (origin.isEmpty()) {
                if (!db.sql(
                                "select exists(select from transfer_request q join member_origin o using(origin_id) where q.request_id=? and o.user_id=? and o.is_first_login_pending=false)")
                        .params(id, user)
                        .query(Boolean.class)
                        .single()) mismatch(id, type);
                continue;
            }
            db.sql(
                            "update transfer_request set status='STORED',account_result=case when account_result='CREATED' then 'CREATED' else 'LINKED' end,result_ref=?,reason_code=null,finalized_at=coalesce(finalized_at,clock_timestamp()) where request_id=?")
                    .params(user, id)
                    .update();
            db.sql(
                            "update migration_member set status='KEEPING',hold_reason=null where origin_id=? and status='HELD' and hold_reason in ('ITG_PASS_REQUIRED','ITG_ACCOUNT_DEFERRED')")
                    .param(origin.get())
                    .update();
        }
    }

    private void mismatch(String request, String type) {
        if (request.isBlank() || request.length() > 40) throw new IllegalArgumentException("계정 요청 번호");
        db.sql(
                        "insert into exception_case(exception_id,target_kind,target_ref,stage_code,occurrence_key,error_class,action_status,required_evidence,is_correction,opened_at) values(?,'REQUEST',?,?,?,'ITG_FIRST_LOGIN_MISMATCH','NEEDED','SERVICE_RECORD',false,now()) on conflict do nothing")
                .params(numbers.nextUuid().toString(), request, type, request)
                .update();
    }
}
