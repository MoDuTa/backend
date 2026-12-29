package com.moduta.integration.application;

import com.moduta.common.core.number.BusinessNumbers;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

@Service
@RequiredArgsConstructor
public class ConfirmWithdrawal {
    private final BusinessNumbers numbers;
    private final JdbcClient db;

    @Transactional
    public void execute(JsonNode data) {
        String user = data.path("userId").asString("");
        String withdrawal = data.path("withdrawalRequestId").asString("");
        if (user.isBlank()
                || withdrawal.isBlank()
                || !data.path("accountRequestIds").isArray()) throw new IllegalArgumentException("탈퇴 확인 정보");
        db.sql(
                        "insert into withdrawal_notice(notice_id,user_id,withdrawal_id,kind,occurred_at) values(?,?,?,'CONFIRMED',?) on conflict do nothing")
                .params(
                        numbers.nextUuid().toString(),
                        user,
                        withdrawal,
                        OffsetDateTime.parse(data.path("confirmedAt").asString()))
                .update();
        var origins = db.sql("""
 select origin_id from member_origin o where terminated_at is null and (user_id=? or (user_id is null and exists(
 select from transfer_request q where q.origin_id=o.origin_id and q.purpose='ACCOUNT' and q.request_id in(select jsonb_array_elements_text(cast(? as jsonb))))))
 order by origin_id for update
 """)
                .params(user, data.path("accountRequestIds").toString())
                .query(String.class)
                .list();
        for (var origin : origins) EndMemberRecords.end(db, origin, "MEMBER_CLOSED");
    }
}
