package com.moduta.account.application.withdrawal;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.*;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.*;

/** F-ACC-26 시민 탈퇴 결과 재확인. 실행 직전에만 요청을 선점한다. */
@Service
@RequiredArgsConstructor
public class RecheckWithdrawals {
    private final WithdrawalAttempts attempts;
    private final WithdrawalCheck check;
    private final WithdrawalResultReplays replays;

    public void execute() {
        for (String id : attempts.due()) check.retry(id);
        replays.replayDue();
    }
}
