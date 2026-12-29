package com.moduta.rental.central.domain.slot;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 해제한 대여 요청 번호와 해제 이력(ERD 3.37). */
@Repository
@RequiredArgsConstructor
public class SlotReleaseRepository {

    private final JdbcClient jdbc;

    /** 탈퇴가 확정된 회원의 이력을 지운다. 회원 번호와 대여 번호가 함께 있어 남기면 끊은 연결을 다시 이을 수 있다(D-RNT-206). */
    public int deleteByUser(String userId) {
        return jdbc.sql("DELETE FROM slot_release WHERE user_id = :userId")
                .param("userId", userId)
                .update();
    }
}
