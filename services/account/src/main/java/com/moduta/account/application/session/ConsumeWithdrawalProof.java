package com.moduta.account.application.session;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.common.web.user.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-ACC-02 시민 소셜 로그인 A2. 탈퇴 신청과 같은 트랜잭션에서 증표를 한 번만 사용한다. */
@Service
@RequiredArgsConstructor
public class ConsumeWithdrawalProof {
    private final SocialAccounts accounts;
    private final SocialTickets tickets;

    @Transactional
    public void execute(CurrentUser user, String proof) {
        if (proof == null || proof.isBlank()) throw ACC_SOCIAL_AUTH_INVALID.failure();
        accounts.lock(user, false);
        var ticket = tickets.take(proof, "PROOF", user);
        var link = ticket.link();
        if (link == null) throw ACC_SOCIAL_AUTH_INVALID.failure();
        accounts.requireIdentity(user.userId(), ticket, link.subject());
    }
}
