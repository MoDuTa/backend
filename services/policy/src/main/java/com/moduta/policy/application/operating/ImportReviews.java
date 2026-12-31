package com.moduta.policy.application.operating;

import static com.moduta.policy.application.operatingquery.OperatingQueries.PRODUCTS_SQL;
import static com.moduta.policy.application.operatingquery.OperatingQueries.RULE_SQL;
import static com.moduta.policy.domain.PolicyError.*;

import com.moduta.common.web.user.CurrentUser;
import com.moduta.policy.application.terms.AuditDeniedAccess;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** F-POL-17 검토할 원본과 시행 중인 정책을 한 시점에 읽는다. */
@Component
@RequiredArgsConstructor
class ImportReviews {
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final AuditDeniedAccess denied;
    static final List<String> MANDATORY = List.of("REFUND", "THEFT", "LOSS");

    String scope(CurrentUser actor, String api, @Nullable String requested) {
        var membership = actor.tenantId();
        if (membership == null || membership.value().equals("000")) throw POL_FORBIDDEN.failure();
        String tenant = membership.value();
        if (requested != null && !tenant.equals(requested)) {
            if (!requested.matches("(?!000)[0-9]{3}")) throw POL_INVALID_INPUT.failure();
            denied.execute(actor, api, "OUT_OF_SCOPE", null, null, requested);
            throw POL_FORBIDDEN.failure();
        }
        return tenant;
    }

    void checkOwner(CurrentUser actor, String tenant, String version) {
        jdbc.sql("SELECT tenant_id FROM document_version WHERE version_id=? AND tenant_id IS DISTINCT FROM ?")
                .param(version)
                .param(tenant)
                .query((r, n) -> Optional.ofNullable(r.getString(1)))
                .optional()
                .ifPresent(owner -> {
                    denied.execute(actor, "API-POL-22", "OUT_OF_SCOPE", version, null, owner.orElse(null));
                    throw POL_FORBIDDEN.failure();
                });
    }

    record Latest(
            long revision,
            long appliedNo,
            boolean ready,
            @Nullable String confirmedVersion,
            ArrayNode sources,
            String version,
            long changeNo,
            String body,
            ObjectNode rule,
            ArrayNode products) {
        List<String> reviewKeys() {
            var keys = new ArrayList<>(MANDATORY);
            for (var source : sources)
                for (var issue : source.path("issues"))
                    keys.add(issue.path("issueKey").asString());
            return keys;
        }

        ObjectNode comparison() {
            var data = rule.objectNode();
            data.put("sourceRevision", revision);
            data.put("importStatus", confirmedVersion == null ? "PENDING" : "CONFIRMED");
            data.set("sources", sources);
            data.put("baseVersionId", version);
            data.put("baseChangeNo", changeNo);
            var current = data.putObject("current").put("body", body);
            current.set("rule", rule);
            current.set("products", products);
            var keys = data.putArray("reviewKeys");
            reviewKeys().forEach(keys::add);
            data.put("confirmedVersionId", confirmedVersion);
            return data;
        }
    }

    Latest latest(String tenant) {
        return jdbc.sql("""
                SELECT i.source_revision, i.ready_applied_no,
                       t.is_import_open AND t.applied_no=i.ready_applied_no AS ready,
                       i.confirmed_version_id, i.sources, d.version_id,
                       (SELECT max(change_no) FROM policy_change WHERE tenant_id=i.tenant_id) AS last_no,
                       d.body, %s AS rule, %s AS products
                FROM policy_import i
                JOIN tenant_snapshot t ON t.tenant_id=i.tenant_id
                JOIN current_document d ON d.tenant_id=i.tenant_id
                WHERE i.tenant_id=?
                ORDER BY i.source_revision DESC LIMIT 1
                """.formatted(RULE_SQL, PRODUCTS_SQL))
                .param(tenant)
                .query((r, n) -> {
                    if (r.getString("rule") == null || r.getLong("last_no") == 0) throw POL_IMPORT_NOT_FOUND.failure();
                    return new Latest(
                            r.getLong("source_revision"),
                            r.getLong("ready_applied_no"),
                            r.getBoolean("ready"),
                            r.getString("confirmed_version_id"),
                            (ArrayNode) json.readTree(r.getString("sources")),
                            r.getString("version_id"),
                            r.getLong("last_no"),
                            r.getString("body"),
                            (ObjectNode) json.readTree(r.getString("rule")),
                            (ArrayNode) json.readTree(r.getString("products")));
                })
                .optional()
                .orElseThrow(POL_IMPORT_NOT_FOUND::failure);
    }
}
