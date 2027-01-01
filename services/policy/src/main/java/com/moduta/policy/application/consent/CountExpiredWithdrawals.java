package com.moduta.policy.application.consent;

import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-POL-15 탈퇴 회원 이력 정리와 만료 파기. 스케줄 없이 기준 시각까지 만료된 기존 분리 건수만 조회한다. */
@Service
@RequiredArgsConstructor
public class CountExpiredWithdrawals {
    private final JdbcClient jdbc;

    @Transactional(readOnly = true)
    public long execute(OffsetDateTime cutoff) {
        return jdbc.sql("SELECT count(*) FROM withdrawal_cleanup WHERE status='SEPARATED' AND expires_at<=?")
                .param(cutoff.truncatedTo(ChronoUnit.MICROS))
                .query(Long.class)
                .single();
    }
}
