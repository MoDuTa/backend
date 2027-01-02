package com.moduta.rental.regional.domain.withdrawal;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 탈퇴 확정 처리 기록(ERD 3.35)과 그 회원의 자료 정리. */
@Repository
@RequiredArgsConstructor
public class WithdrawalRepository {

    /** 회원 번호를 가진 업무 테이블. 시도권은 행을 지운다. */
    private static final List<String> LINKED_TABLES =
            List.of("rent_request", "rental", "user_report", "signature_mismatch_report", "migrated_rental");

    private final JdbcClient jdbc;

    /** 같은 회원의 탈퇴 확정, 이관 대여 저장, 서명 불일치 보고를 차례로 처리하게 한다. 지역에는 회원마다 하나인 행이 없어 번호로 잠근다. 트랜잭션이 끝나면 풀린다. */
    public void lockUser(String userId) {
        jdbc.sql("""
                SELECT pg_advisory_xact_lock(hashtextextended(current_schema() || ':withdrawal:' || :userId, 0))
                """).param("userId", userId).query().singleRow();
    }

    /** 탈퇴가 확정된 회원인지. {@link #lockUser} 뒤에 부른다. */
    public boolean isConfirmed(String userId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM withdrawal_done WHERE user_id = :userId)")
                .param("userId", userId)
                .query(Boolean.class)
                .single();
    }

    /** 탈퇴 확정을 남긴다. 이미 처리한 탈퇴 요청이면 0이다. */
    public int insertIfAbsent(
            String userId, String withdrawalRequestId, OffsetDateTime confirmedAt, OffsetDateTime cleanedAt) {
        return jdbc.sql("""
                INSERT INTO withdrawal_done (user_id, withdrawal_request_id, confirmed_at, cleaned_at)
                VALUES (:userId, :requestId, :confirmedAt, :cleanedAt)
                ON CONFLICT (user_id, withdrawal_request_id) DO NOTHING
                """)
                .param("userId", userId)
                .param("requestId", withdrawalRequestId)
                .param("confirmedAt", confirmedAt)
                .param("cleanedAt", cleanedAt)
                .update();
    }

    /** 대여, 요금, 신고 기록은 두고 회원 번호만 지운다. 시도권은 대여 번호로 회원을 다시 이을 수 있어 지운다(D-RNT-206). */
    public void unlink(String userId) {
        // 시도권을 먼저 지운다. 진행 중인 승인은 시도권을 바꾼 뒤 대여 요청을 넣으므로, 여기서 그 승인을 기다려야 아래에서 새 대여 요청이 보인다
        jdbc.sql("DELETE FROM rent_ticket WHERE user_id = :userId")
                .param("userId", userId)
                .update();
        for (String table : LINKED_TABLES) {
            jdbc.sql("UPDATE " + table + " SET user_id = NULL WHERE user_id = :userId")
                    .param("userId", userId)
                    .update();
        }
    }
}
