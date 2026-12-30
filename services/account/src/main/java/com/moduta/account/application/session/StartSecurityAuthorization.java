package com.moduta.account.application.session;

import com.moduta.account.application.port.SocialProvider;
import com.moduta.account.domain.*;
import com.moduta.common.core.number.BusinessNumbers;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-ACC-32~34 소셜 재인증 시작(API-ACC-87) */
@Service
@RequiredArgsConstructor
public class StartSecurityAuthorization {
    private final SecurityTickets tickets;
    private final SocialProvider client;
    private final BusinessNumbers numbers;
    private final PersonalData data;

    public record Command(String provider, String purpose, String flowId) {}

    public record Result(String authorizationId, String authorizationUrl) {
        @Override
        public String toString() {
            return "Authorization[redacted]";
        }
    }

    @Transactional
    public Result execute(Command command) {
        SocialAccounts.provider(command.provider());
        SecurityTickets.validatePurpose(command.purpose(), true);
        SecurityTickets.requireId(command.flowId());
        String id = numbers.next(), state = data.randomToken(32);
        String url = client.authorizeUrl(command.provider(), state);
        tickets.start(
                id, state, command.provider(), command.purpose(), command.flowId(), binding(id, command, state, url));
        return new Result(id, url);
    }

    static String binding(String id, Command command, String state, String url) {
        return AccountInputs.digest(
                String.join("|", id, command.provider(), command.purpose(), command.flowId(), state, url));
    }
}
