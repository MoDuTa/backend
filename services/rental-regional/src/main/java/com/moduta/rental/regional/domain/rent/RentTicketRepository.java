package com.moduta.rental.regional.domain.rent;

import java.time.OffsetDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 대여 시도권(ERD 3.1). 만료는 저장하지 않고 발급 시각으로 계산한다. */
@Repository
@RequiredArgsConstructor
public class RentTicketRepository {

    private static final int MAX_TRIES = 5;

    private final JdbcClient jdbc;

    /**
     * 같은 이용자의 앞 시도권을 무효로 바꾸고 새 시도권을 넣는다.
     *
     * <p>같은 이용자의 사전 조회 둘이 겹치면 늦게 넣는 쪽이 앞의 것을 기다렸다가 무효로 바꾼다. 나중에 답한 번호가 유효하다.
     */
    public void replaceValid(RentTicket ticket) {
        for (int tried = 0; tried < MAX_TRIES; tried++) {
            jdbc.sql("UPDATE rent_ticket SET status = 'VOID' WHERE user_id = :userId AND status = 'VALID'")
                    .param("userId", ticket.userId())
                    .update();
            if (insertIfNoValid(ticket) == 1) {
                return;
            }
        }
        throw new IllegalStateException("같은 이용자의 사전 조회가 계속 겹쳐 시도권을 만들지 못했습니다");
    }

    /** 상태와 만료를 보지 않고 읽는다. */
    public Optional<RentTicket> find(String rentRequestId) {
        return jdbc.sql("""
                SELECT rent_request_id, user_id, bike_no, station_id, policy_version, pass_id, ride_minutes, issued_at
                FROM rent_ticket WHERE rent_request_id = :id
                """)
                .param("id", rentRequestId)
                .query((rs, row) -> new RentTicket(
                        rs.getString("rent_request_id"),
                        rs.getString("user_id"),
                        rs.getString("bike_no"),
                        rs.getString("station_id"),
                        rs.getString("policy_version"),
                        rs.getString("pass_id"),
                        rs.getInt("ride_minutes"),
                        rs.getObject("issued_at", OffsetDateTime.class)))
                .optional();
    }

    /** 지금 첫 승인에 쓸 수 있는 시도권인지. {@code issuedAfter}는 {@link #useIfValid}와 같다. */
    public boolean isUsable(String rentRequestId, OffsetDateTime issuedAfter) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM rent_ticket
                               WHERE rent_request_id = :id AND status = 'VALID' AND issued_at > :issuedAfter)
                """)
                .param("id", rentRequestId)
                .param("issuedAfter", issuedAfter)
                .query(Boolean.class)
                .single();
    }

    /**
     * 유효한 시도권을 첫 승인에 쓴다.
     *
     * @param issuedAfter 승인 요청을 받은 시각에서 60초를 뺀 시각. 이때 이전에 발급했으면 만료다
     * @return 0이면 만료했거나 무효이거나 이미 썼다
     */
    public int useIfValid(String rentRequestId, OffsetDateTime issuedAfter) {
        return jdbc.sql("""
                UPDATE rent_ticket SET status = 'USED'
                WHERE rent_request_id = :id AND status = 'VALID' AND issued_at > :issuedAfter
                """)
                .param("id", rentRequestId)
                .param("issuedAfter", issuedAfter)
                .update();
    }

    private int insertIfNoValid(RentTicket ticket) {
        return jdbc.sql("""
                INSERT INTO rent_ticket
                    (rent_request_id, user_id, bike_no, station_id, policy_version, pass_id, ride_minutes, issued_at)
                VALUES (:id, :userId, :bikeNo, :stationId, :policyVersion, :passId, :rideMinutes, :issuedAt)
                ON CONFLICT (user_id) WHERE status = 'VALID' DO NOTHING
                """)
                .param("id", ticket.rentRequestId())
                .param("userId", ticket.userId())
                .param("bikeNo", ticket.bikeNo())
                .param("stationId", ticket.stationId())
                .param("policyVersion", ticket.policyVersion())
                .param("passId", ticket.passId())
                .param("rideMinutes", ticket.rideMinutes())
                .param("issuedAt", ticket.issuedAt())
                .update();
    }
}
