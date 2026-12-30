package com.moduta.account.application.staff;

import com.moduta.account.application.session.SessionTermination;
import com.moduta.account.domain.SessionState;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** F-ACC-13 관리자 계정 변경, F-ACC-16 배송기사 임시 비밀번호 재발급. 계정 잠금 전 원본 확인 표시가 필요하다. */
@Component
@RequiredArgsConstructor
public class StaffSessions {
    private final SessionTermination termination;

    public boolean prepare(SessionState before) {
        return before.sessionId() == null || termination.prepare(before);
    }

    public void end(SessionState locked, Instant now) {
        if (locked.sessionId() != null) termination.endPrepared(locked, now, "REISSUE");
    }
}
