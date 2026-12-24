package com.moduta.gateway.route;

import static com.moduta.gateway.error.GatewayFailure.missing;

import com.moduta.common.core.user.UserRole;
import com.moduta.gateway.error.GatewayFailure;
import com.moduta.gateway.session.VerifiedSession;
import java.util.*;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.http.server.PathContainer;
import org.springframework.web.util.pattern.*;

@ConfigurationProperties("moduta.gateway")
public record GatewayRules(List<Rule> rules, @Nullable Map<String, Region> regions) {
    public enum Access {
        PUBLIC,
        SESSION,
        DEVICE
    }

    public enum Scope {
        CENTRAL,
        REGION,
        OWN,
        PREFIX,
        DEVICE,
        HISTORY,
        OWN_HISTORY
    }

    public enum Region {
        ACTIVE,
        REMOVED,
        BLOCKED
    }

    public enum Limit {
        NONE,
        RENTAL,
        REAUTH,
        LOGIN,
        SOCIAL,
        CHALLENGE,
        VERIFY,
        PRESENTATION,
        PHONE,
        PREVIOUS_PHONE,
        NEW_PHONE
    }

    public record Rule(
            String id,
            String service,
            Scope scope,
            Access access,
            @Nullable Set<UserRole> roles,
            boolean withdrawing,
            boolean stopping,
            boolean passwordChange,
            @DefaultValue("10") int timeoutSeconds,
            @DefaultValue("1") int bodyMb,
            boolean billingVersion,
            List<String> paths) {
        public void authorize(VerifiedSession s) {
            if (s.isLogoutOnly()) throw new GatewayFailure(403, "PASSWORD_CHANGE_REQUIRED");
            switch (s.sessionType()) {
                case "NORMAL" -> {
                    if (!"ACTIVE".equals(s.accountStatus())) throw new GatewayFailure(401, "SESSION_ENDED");
                }
                case "FIRST_CHANGE_RESTRICTED" -> {
                    if (!passwordChange) throw new GatewayFailure(403, "PASSWORD_CHANGE_REQUIRED");
                }
                case "READY_CHECK_PENDING" -> throw new GatewayFailure(403, "READY_CHECK_PENDING");
                case "PROCESSING_RESTRICTED" -> {
                    if ("DRIVER".equals(s.roleCode()) && "STOPPING".equals(s.accountStatus())) {
                        if (!stopping) throw new GatewayFailure(403, "DRIVER_STOP_IN_PROGRESS");
                    } else if ("CITIZEN".equals(s.roleCode()) && "WITHDRAWING".equals(s.accountStatus())) {
                        if (!withdrawing) throw new GatewayFailure(403, "WITHDRAWAL_IN_PROGRESS");
                    } else throw new GatewayFailure(401, "SESSION_ENDED");
                }
                default -> throw new GatewayFailure(401, "SESSION_ENDED");
            }
            if (roles != null && !roles.contains(UserRole.valueOf(s.roleCode())))
                throw new GatewayFailure(403, "FORBIDDEN");
        }
    }

    public record Match(String method, PathPattern pattern, Rule rule, Limit limit) {}

    public List<Match> compile() {
        List<Match> result = new ArrayList<>();
        for (var rule : rules) {
            for (String line : rule.paths()) {
                String[] parts = line.split(" ", 3);
                PathPattern path = PathPatternParser.defaultInstance.parse(parts[1]);
                for (String method : parts[0].split(",", -1))
                    result.add(new Match(method, path, rule, parts.length == 3 ? Limit.valueOf(parts[2]) : Limit.NONE));
            }
        }
        result.sort(Comparator.comparing(Match::pattern, PathPattern.SPECIFICITY_COMPARATOR));
        return List.copyOf(result);
    }

    public static Rule match(List<Match> routes, String method, String raw) {
        return resolve(routes, method, raw).rule();
    }

    public static Match resolve(List<Match> routes, String method, String raw) {
        if (!raw.startsWith("/api/")
                || raw.contains("//")
                || raw.contains(";")
                || raw.contains("\\")
                || raw.matches("(?i).*(%2f|%5c|%3b|%2e|%25|%00).*")
                || raw.matches(".*/\\.{1,2}(/.*)?")) throw missing();
        var path = PathContainer.parsePath(raw.substring(4));
        return routes.stream()
                .filter(m -> m.method.equals(method) && m.pattern.matches(path))
                .findFirst()
                .orElseThrow(() -> missing());
    }
}
