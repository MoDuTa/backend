package com.moduta.rental.regional.domain.rental;

import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 보낸 알림(ERD 3.7). 같은 원인 번호의 알림은 한 번만 보낸다. */
@Repository
@RequiredArgsConstructor
public class NoticeSentRepository {

    private final JdbcClient jdbc;

    /**
     * 0이면 이미 보낸 알림이다.
     *
     * @param rentalId 지자체 통신 장애처럼 대여의 알림이 아니면 null
     */
    public int insertIfAbsent(String causeId, String noticeType, @Nullable String rentalId, OffsetDateTime validUntil) {
        return jdbc.sql("""
                INSERT INTO notice_sent (cause_id, notice_type, rental_id, valid_until)
                VALUES (:causeId, :noticeType, :rentalId, :validUntil)
                ON CONFLICT (cause_id) DO NOTHING
                """)
                .param("causeId", causeId)
                .param("noticeType", noticeType)
                .param("rentalId", rentalId)
                .param("validUntil", validUntil)
                .update();
    }
}
