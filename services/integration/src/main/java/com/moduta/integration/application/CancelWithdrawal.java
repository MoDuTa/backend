package com.moduta.integration.application;

import com.moduta.common.core.number.BusinessNumbers;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/** F-ITG-10 P1 탈퇴 취소 후 승계 재요청 예약 */
@Service
@RequiredArgsConstructor
public class CancelWithdrawal {
    private final BusinessNumbers numbers;
    private final JdbcClient db;

    @Transactional
    public void execute(JsonNode data, OffsetDateTime canceledAt) {
        String user = data.path("userId").asString("");
        String withdrawal = data.path("withdrawalRequestId").asString("");
        if (user.isBlank() || withdrawal.isBlank()) throw new IllegalArgumentException("탈퇴 취소 정보");
        db.sql(
                        "insert into withdrawal_notice(notice_id,user_id,withdrawal_id,kind,occurred_at) values(?,?,?,'CANCELED',?) on conflict do nothing")
                .params(numbers.nextUuid().toString(), user, withdrawal, canceledAt)
                .update();
        // 거절 응답의 저장과 같은 원천을 잠가 어느 쪽이 먼저 와도 한 번만 예약한다.
        db.sql(
                        "select origin_id from member_origin where user_id=? and terminated_at is null order by origin_id for update")
                .param(user)
                .query(String.class)
                .list();
        reserve(db, user, withdrawal);
    }

    /** 원천을 잠근 뒤 부른다. 요청은 보류로 두고 실제로 보낼 때만 바꾼다. 운영 중지 중에도 취소를 기록하기 위해서다. */
    static void reserve(JdbcClient db, String user, String withdrawal) {
        db.sql("""
 with reserved as (
  update pass_rejection r set notice_id=n.notice_id
  from withdrawal_notice n, transfer_request q, member_origin o
  where r.user_id=? and r.withdrawal_id=? and r.notice_id is null and r.retried_at is null
  and n.user_id=r.user_id and n.withdrawal_id=r.withdrawal_id and n.kind='CANCELED'
  and q.request_id=r.request_id and q.attempt_no=r.attempt_no
  and q.status='HELD' and q.reason_code='ITG_PASS_WITHDRAWAL_PENDING'
  and o.origin_id=q.origin_id and o.user_id=r.user_id and o.terminated_at is null
  and not exists(select from withdrawal_notice c where c.user_id=r.user_id and c.kind='CONFIRMED')
  returning q.item_id
 )
 update migration_item i set status='RETRY'
 from reserved, migration_member m, migration b
 where i.item_id=reserved.item_id and i.status='HELD' and i.reason_code='ITG_PASS_WITHDRAWAL_PENDING'
 and m.member_id=i.member_id and b.migration_id=m.migration_id
 and b.phase='FINAL' and b.status='VERIFIED' and b.is_current and b.revoked_at is null
 """).params(user, withdrawal).update();
    }
}
