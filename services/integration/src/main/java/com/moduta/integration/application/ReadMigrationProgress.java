package com.moduta.integration.application;

import static com.moduta.integration.domain.ProgressError.*;

import com.moduta.common.core.response.PageResponse;
import com.moduta.common.web.page.CursorCodec;
import java.time.OffsetDateTime;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** API-ITG-07. 계정 대조가 끝난 후 다시 읽은 지역 자료만 표시한다. */
@Service
@RequiredArgsConstructor
public class ReadMigrationProgress {
    private final RecoverMember recover;
    private final JdbcClient db;
    private final AssetPermission permission;
    private final Environment env;
    private final CursorCodec cursors;
    private final com.moduta.common.persistence.DatabaseTime databaseTime;
    private static final String API = "API-ITG-07";
    private static final long CURSOR_LIFETIME = java.time.Duration.ofMinutes(15).toMillis();

    public record Position(@Nullable String key, long expiresAtMillis) {}

    public record Item(
            String organizationName,
            String category,
            String status,
            @Nullable String passResult,
            @Nullable OffsetDateTime originalExpiresAt,
            @Nullable String reason,
            @Nullable String nextAction,
            @Nullable String contact) {}

    private record Line(String org, String origin, Item item) {
        String key() {
            var rank = switch (item.category) {
                case "OVERALL", "ACCOUNT" -> 0;
                case "PASS" -> 1;
                case "RENTAL" -> 2;
                default -> 3;
            };
            return String.join(
                    "\u0001",
                    item.organizationName,
                    digest(org),
                    origin.isEmpty() ? "" : digest(origin),
                    Integer.toString(rank),
                    digest(item.toString()));
        }

        private static String digest(String text) {
            return ReceiveAssets.digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    private static final Set<String> CORRECTION = Set.of(
            "ITG_RENTAL_MAPPING_UNKNOWN",
            "ITG_SCHEMA_INVALID",
            "ITG_TERMS_UNSUPPORTED",
            "ITG_TRANSFER_CONFLICT",
            "ITG_PASS_OWNED_BY_OTHER",
            "ITG_CLOSE_CHECK_FAILED",
            "ITG_MEMBER_CONFLICT");

    private static final String SQL = """
 with eligible as (
 select distinct on (o.origin_id) o.origin_id,m.member_id,b.legacy_org_id,m.status,b.source_version
 from member_origin o join migration_member m using(origin_id) join migration b using(migration_id)
 join tenant_state s on s.singleton_id=1
 where o.user_id=? and o.terminated_at is null and m.transfer_refused_at is null
 and m.status not in ('ENDED','HELD') and not coalesce(s.scheduled_status='ENDED' and s.scheduled_at<=now(),false) and b.status='VERIFIED' and b.is_current and b.revoked_at is null
 and b.phase in ('FINAL','ROSTER') and s.status in ('READY','ACTIVE','PAUSED')
 and jsonb_exists(s.scope_org_ids,b.legacy_org_id)
 and (s.service_opened_at is null or clock_timestamp()<member_deadline(o.origin_id,s.service_opened_at))
 and exists(select from transfer_request a where a.origin_id=o.origin_id and a.purpose='ACCOUNT' and a.status='STORED' and a.result_ref=o.user_id and a.account_result in ('LINKED','CREATED'))
 and not exists(select from migration_member h where h.origin_id=o.origin_id and (h.transfer_refused_at is not null or h.hold_reason in ('ITG_NAME_MISMATCH','ITG_BIRTH_DATE_MISMATCH')))
 and not exists(select from transfer_request c where c.origin_id=o.origin_id and c.purpose='MEMBER_CLOSE' and c.status<>'REJECTED')
 and not exists(select from migration newer where b.phase='ROSTER' and newer.phase='FINAL' and newer.legacy_org_id=b.legacy_org_id and newer.is_current)
 order by o.origin_id,b.phase,b.verified_at desc
 )
 select e.*,f.kind,i.reason_code,bool_and(e.status='COMPLETED') over(partition by e.legacy_org_id) done,i.status item_status,q.pass_result,q.original_expires_at,w.verified_version>w.applied_version pending_correction
 from eligible e left join migration_item i on i.member_id=e.member_id and i.status<>'ENDED'
 left join migration_file f on f.file_id=i.file_id
 left join transfer_request q on q.item_id=i.item_id and q.purpose='PASS' and q.status='STORED'
 left join wallet_progress w on w.item_id=i.item_id
 order by e.legacy_org_id,e.origin_id,case f.kind when 'PASS' then 1 when 'RENTAL' then 2 else 3 end,i.import_item_id
 """;

    public PageResponse<Item> execute(String user, String region, @Nullable String cursor, int size) {
        if (!permission.region().equals(region)) throw ITG_FORBIDDEN.failure();
        long now = databaseTime.now().toEpochMilli();
        long latestExpiry = now + CURSOR_LIFETIME;
        var position = cursors.decode(cursor, Position.class, API, user, region, size);
        String after = position == null ? null : position.key();
        long expiresAt = position == null ? latestExpiry : position.expiresAtMillis();
        if (position != null
                && (expiresAt <= now || expiresAt > latestExpiry || after == null || !after.contains("\u0001")))
            throw ITG_INVALID_CURSOR.failure();
        String state = db.sql(
                        "select case when scheduled_status='ENDED' and scheduled_at<=now() then 'ENDED' else status end from tenant_state where singleton_id=1")
                .query(String.class)
                .optional()
                .orElseThrow(ITG_UNAVAILABLE::failure);
        if (state.equals("ENDED")) throw ITG_REGION_CLOSED.failure();
        if (!Set.of("READY", "ACTIVE", "PAUSED").contains(state)) throw ITG_UNAVAILABLE.failure();
        try {
            recover.executeForUser(user);
        } catch (org.springframework.dao.DataAccessException
                | org.springframework.transaction.TransactionException unavailable) {
            // 재확인 트랜잭션이 실패해도 아래에서 마지막으로 저장된 상태를 새로 조회한다.
        }
        Set<Line> lines = new LinkedHashSet<>();
        db.sql(SQL)
                .param(user)
                .query((r, index) -> {
                    String org = r.getString("legacy_org_id");
                    String name = env.getProperty("moduta.migration.organization-name." + org, "");
                    String limit = env.getProperty("moduta.migration.progress-until." + org, "");
                    if (name.isBlank() || limit.isBlank()) throw ITG_UNAVAILABLE.failure();
                    try {
                        if (!OffsetDateTime.parse(limit).isAfter(OffsetDateTime.now(java.time.ZoneOffset.UTC)))
                            return false;
                    } catch (java.time.DateTimeException invalid) {
                        throw ITG_UNAVAILABLE.failure();
                    }
                    String origin = r.getString("origin_id");
                    boolean done = r.getBoolean("done");
                    lines.add(new Line(
                            org,
                            done ? "" : origin,
                            new Item(
                                    name,
                                    done ? "OVERALL" : "ACCOUNT",
                                    done ? "COMPLETED" : "STORED",
                                    null,
                                    null,
                                    done ? "이관 대상 자료 확인 완료" : null,
                                    null,
                                    null)));
                    String kind = r.getString("kind");
                    if (kind == null || !Set.of("PASS", "RENTAL", "WALLET").contains(kind)) return true;
                    String pass = r.getString("pass_result");
                    String code = Objects.toString(r.getString("reason_code"), "");
                    boolean walletHeld = "HELD".equals(r.getString("item_status")) && "ITG_WALLET_HELD".equals(code);
                    boolean correction = r.getBoolean("pending_correction") && !walletHeld;
                    if (done && !"EXPIRED".equals(pass) && !correction && !walletHeld) return true;
                    String status = correction
                            ? "IN_PROGRESS"
                            : switch (r.getString("item_status")) {
                                case "CONFIRMED" -> "STORED";
                                case "EXCLUDED" -> "EXCLUDED";
                                case "HELD" -> "HELD";
                                case "PROCESSING", "RETRY" -> "IN_PROGRESS";
                                default -> "PENDING";
                            };
                    boolean review = correction || ("HELD".equals(status) && CORRECTION.contains(code));
                    String contact = review ? env.getProperty("moduta.migration.progress-contact." + org) : null;
                    if (review && (contact == null || contact.isBlank())) throw ITG_UNAVAILABLE.failure();
                    String reason = correction
                            ? "마일리지 정정 확인 중"
                            : "EXPIRED".equals(pass)
                                    ? "기존 이용권이 원래 만료일에 만료되어 발급되지 않았습니다."
                                    : "EXCLUDED".equals(status) && kind.equals("RENTAL") ? "이관 대상에서 제외된 대여 이력" : null;
                    if (walletHeld) reason = "마일리지 정정 확인 중";
                    if (review && !correction) reason = "기존 기관에서 자료를 확인하고 있습니다";
                    String action = correction
                            ? "기존 기관에서 자료를 확인하고 있습니다"
                            : review ? "기존 기관의 안내를 확인해 주세요." : "WAITING".equals(pass) ? "내 이용권에서 확인해 주세요." : null;
                    lines.add(new Line(
                            org,
                            origin,
                            new Item(
                                    name,
                                    kind,
                                    status,
                                    pass,
                                    "EXPIRED".equals(pass)
                                            ? r.getObject("original_expires_at", OffsetDateTime.class)
                                            : null,
                                    reason,
                                    action,
                                    contact)));
                    return true;
                })
                .list();
        if (lines.isEmpty()) throw ITG_NO_ACTIVE_LINK.failure();
        var sorted = new TreeMap<String, Item>();
        for (var line : lines) sorted.put(line.key(), line.item);
        var remaining = after == null ? sorted : sorted.tailMap(after, false);
        var page = remaining.entrySet().stream().limit(size).toList();
        String next = remaining.size() > size
                ? cursors.encode(new Position(page.getLast().getKey(), expiresAt), API, user, region, size)
                : null;
        return PageResponse.of(page.stream().map(Map.Entry::getValue).toList(), next, size);
    }
}
