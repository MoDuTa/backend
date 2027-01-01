package com.moduta.notification.application.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** F-NTF-04 계정 이벤트에 따른 푸시 등록 정리. 실패 시 먼저 커밋한 차단은 계속 유효하다. */
@Component
@RequiredArgsConstructor
public class RemoveRegistration {
    private final JdbcClient jdbc;

    @Transactional
    public void execute(BlockRegistration.Target target) {
        if (target.session() == null) {
            jdbc.sql("DELETE FROM push_registration WHERE account_id=?")
                    .param(target.account())
                    .update();
        } else {
            jdbc.sql("DELETE FROM push_registration WHERE account_id=? AND session_id=?")
                    .params(target.account(), target.session())
                    .update();
        }
    }
}
