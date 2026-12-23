package com.moduta.gateway.route;

import com.moduta.common.core.deployment.*;
import com.moduta.gateway.error.GatewayFailure;
import com.moduta.gateway.route.GatewayRules.*;
import com.moduta.gateway.session.VerifiedSession;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** F-GWY-01 로그인이 필요한 요청 처리, F-GWY-02 공개 요청 처리, F-GWY-03 단말 메시지 보내기 */
@Component
@RequiredArgsConstructor
public class Destinations {
    private final ServiceAddresses addresses;
    private final ModutaProperties deployment;
    private final GatewayRules rules;

    public record Target(String baseUrl, @Nullable String tenantId) {}

    public Target resolve(Rule rule, String path, @Nullable String candidate, @Nullable VerifiedSession session) {
        Scope scope = rule.scope();
        if (scope == Scope.CENTRAL) return new Target(addresses.baseUrl(DeploymentNames.central(rule.service())), null);
        String[] segments = path.split("/", -1);
        String prefix = segments.length > 4 && segments[4].length() >= 3 ? segments[4].substring(0, 3) : "";
        String tenant = scope == Scope.DEVICE ? prefix : candidate;
        if (tenant == null || !tenant.matches("[0-9]{3}") || tenant.equals("000"))
            throw new GatewayFailure(400, "TENANT_ID_INVALID");
        if (scope == Scope.PREFIX && !tenant.equals(prefix)) throw new GatewayFailure(403, "TENANT_MISMATCH");
        // RT-GWY-03은 시민과 기사가 함께 쓰지만 기사만 소속 지자체까지 대조한다.
        boolean driver = session != null && "DRIVER".equals(session.roleCode());
        if ((scope == Scope.OWN || scope == Scope.OWN_HISTORY || (scope == Scope.PREFIX && driver))
                && (session == null || !tenant.equals(session.tenantId())))
            throw new GatewayFailure(403, "TENANT_MISMATCH");
        Region region = rules.regions() == null ? null : rules.regions().get(tenant);
        if (region == null
                && deployment.local() != null
                && deployment.local().ports().containsKey("rental.region-" + tenant)) region = Region.ACTIVE;
        if (region == null) throw new GatewayFailure(404, "TENANT_NOT_FOUND");
        if (scope == Scope.HISTORY || scope == Scope.OWN_HISTORY)
            return new Target(addresses.baseUrl(DeploymentNames.central(rule.service())), tenant);
        if (region != Region.ACTIVE) throw new GatewayFailure(410, "TENANT_REMOVED");
        return new Target(addresses.baseUrl(DeploymentNames.region(rule.service(), new TenantId(tenant))), tenant);
    }
}
