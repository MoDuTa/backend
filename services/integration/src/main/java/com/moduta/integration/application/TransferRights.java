package com.moduta.integration.application;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.integration.infra.RightsClients.*;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-ITG-10·11 연결 회원의 이관 항목 전송 및 응답 대조. */
@Service
@RequiredArgsConstructor
public class TransferRights {
    private final JdbcClient db;
    private final TenantRecoveryAlerts alerts;
    private final TransactionTemplate tx;
    private final BusinessNumbers numbers;
    private final JsonMapper json;
    private final AssetPermission permission;
    private final Billing billing;
    private final Mileage mileage;
    private final Rental rental;
    // API-PAY-15. 지역별 대응표와 Payment 새 규격 배포 뒤 활성화한다.
    public interface LegacyPayment {
        // 지역별 승인된 대응표에서만 조회한다. 외부 호출 없이 동작해야 한다.
        Optional<String> methodType(String sourceSystemId, String legacyMethod);

        JsonNode send(String request, JsonNode body);

        JsonNode find(String tenant, String request);
    }

    private final Optional<LegacyPayment> payment;

    private record Item(
            String id,
            String member,
            String origin,
            String item,
            String kind,
            String user,
            String org,
            String system,
            String code,
            String account,
            String version,
            String batch,
            String closure,
            OffsetDateTime closed,
            JsonNode values) {}

    private record Transfer(String id, Item item, JsonNode body, int attempt) {}

    private record Saved(String reference, String pass, String first) {}

    private static void check(boolean ok) {
        if (!ok) throw new IllegalArgumentException("권리 대조 실패");
    }

    private static String value(JsonNode v, String key) {
        String text = v.path(key).asString("");
        check(!text.isBlank());
        return text;
    }

    // B.1 재시도 간격. 앞의 값은 지금까지 답을 받지 못했거나 같은 사유로 거절된 횟수다.
    private static String retryDelay(String count) {
        return "(select case when n>10 then interval '1 hour' when n>3 then interval '5 minutes' when n=3 then interval '30 seconds'"
                + " when n=2 then interval '5 seconds' else interval '1 second' end from (select " + count
                + " as n) counted)";
    }

    // 탈퇴 취소를 확인했고 아직 다시 보내지 않은 마지막 거절
    private static String canceledRejection(String request) {
        return "select from pass_rejection r join withdrawal_notice n on n.notice_id=r.notice_id and n.kind='CANCELED' where r.request_id=%1$s.request_id and r.attempt_no=%1$s.attempt_no and r.retried_at is null"
                .formatted(request);
    }

    // 같은 회원의 앞선 이용권을 기다려야 하는지 본다. 탈퇴가 취소됐고 현재 판에서 보내지 않을 미저장 건은 기다리지 않는다.
    // 이미 보낸 건이 겹치면 미확정 전송을 먼저 해소하고, 탈퇴 보류 건끼리는 최초 전송 순서를 지킨다.
    private static String earlierPass(String user, String item) {
        return """
 select from transfer_request p join member_origin po using(origin_id)
 where po.user_id=%s and p.purpose='PASS' and p.item_id<>%s and (p.status in ('PROCESSING','UNKNOWN','RETRY') or p.reason_code='ITG_PASS_WITHDRAWAL_PENDING')
 and not (p.status='HELD' and p.reason_code='ITG_PASS_WITHDRAWAL_PENDING' and exists(
 select from transfer_request sent where sent.item_id=%s and sent.purpose='PASS'
 and (sent.status in ('PROCESSING','UNKNOWN') or (sent.status='HELD' and sent.reason_code='ITG_PASS_WITHDRAWAL_PENDING'
 and (sent.first_sent_at,sent.request_id collate "C")<(p.first_sent_at,p.request_id collate "C")))))
 and not exists(select from migration_item held join migration_member m using(member_id) join migration b using(migration_id)
 where held.item_id=p.item_id and held.status='HELD' and held.reason_code='ITG_COMPARISON_PENDING'
 and b.is_current and b.phase='FINAL' and b.status='VERIFIED' and b.revoked_at is null)
 and not (p.status='HELD' and exists(%s) and not exists(select from migration_item live join migration_member m using(member_id) join migration b using(migration_id)
 where live.item_id=p.item_id and live.status in ('WAITING','RETRY','PROCESSING')
 and b.is_current and b.phase='FINAL' and b.status='VERIFIED' and b.revoked_at is null))
 """.formatted(user, item, item, canceledRejection("p"));
    }

    private static String lastRejectionAttempt(String requestId) {
        return "coalesce((select max(attempt_no) from pass_rejection where request_id=" + requestId + "),0)";
    }

    private static final String SOURCE = """
 from migration_item i join migration_member m using(member_id) join migration b using(migration_id)
 join member_origin o using(origin_id) join item_origin a on a.item_id=i.item_id and a.origin_id=o.origin_id
 join temporary_record t on t.import_item_id=i.import_item_id join tenant_state s on s.singleton_id=1
 join transfer_request q on q.origin_id=o.origin_id and q.purpose='ACCOUNT' and q.status='STORED'
 where b.status='VERIFIED' and b.phase='FINAL' and b.is_current and b.revoked_at is null and b.open_trades=0
 and m.status in ('KEEPING','APPLYING','COMPARING') and m.transfer_refused_at is null
 and o.user_id is not null and o.is_first_login_pending is false and o.terminated_at is null
 and not exists(select 1 from transfer_request prior where prior.item_id=i.item_id and prior.first_sent_at is not null and prior.status<>'STORED' and
 (clock_timestamp()>=coalesce(case when a.kind<>'PASS' then t.expires_at end,member_deadline(o.origin_id,s.service_opened_at)) or
 (prior.status='RETRY' and prior.reason_code='ITG_RENTAL_COPY_PENDING' and prior.responded_at+interval '5 minutes'>clock_timestamp()) or
 (prior.status='HELD' and prior.reason_code='ITG_PASS_WITHDRAWAL_PENDING' and exists(
 """
            + canceledRejection("prior") + " and r.rejected_at+"
            + retryDelay(
                    "(select count(*) from pass_rejection x where x.request_id=r.request_id and x.withdrawal_id=r.withdrawal_id)")
            + """
>clock_timestamp())) or
 (prior.status='UNKNOWN' and prior.updated_at+
 """
            + retryDelay("prior.attempt_no-" + lastRejectionAttempt("prior.request_id"))
            + """
>clock_timestamp())))
 and (a.kind<>'PASS' or not exists(
 """
            + earlierPass("o.user_id", "i.item_id") + """
 ))
 and (a.kind<>'PAYMENT' or (? and not exists(select from payment_check c join transfer_request r using(request_id) where r.item_id=i.item_id and c.expires_at<=now() and r.status in ('UNKNOWN','PROCESSING','RETRY')))) and s.status='ACTIVE' and s.service_opened_at<=clock_timestamp()
 and clock_timestamp()<member_deadline(o.origin_id,s.service_opened_at)+interval '30 days'
 and (clock_timestamp()<member_deadline(o.origin_id,s.service_opened_at) or o.first_login_completed_at<member_deadline(o.origin_id,s.service_opened_at)
 or (o.first_login_completed_at is null and not o.was_first_login_pending and o.first_login_source is null and q.account_result='LINKED'))
 and not exists(select from transfer_request x where x.origin_id=o.origin_id and x.purpose='MEMBER_CLOSE' and x.status<>'REJECTED')
 """;

    // F-ITG-11 전송할 행이 없는 회원도 같은 완료 조건으로 점검한다.
    private static final String COMPLETABLE = """
 from migration_member m join migration b using(migration_id) join member_origin o using(origin_id)
 join tenant_state s on s.singleton_id=1
 where b.status='VERIFIED' and b.phase='FINAL' and b.is_current and b.revoked_at is null and b.open_trades=0
 and m.status in ('KEEPING','APPLYING','COMPARING') and m.transfer_refused_at is null
 and o.user_id is not null and o.is_first_login_pending is false and o.terminated_at is null
 and s.status='ACTIVE' and s.service_opened_at<=now()
 and exists(select from transfer_request q where q.origin_id=o.origin_id and q.purpose='ACCOUNT' and q.status='STORED')
 and not exists(select from transfer_request q where q.origin_id=o.origin_id and
 ((q.purpose='MEMBER_CLOSE' and q.status<>'REJECTED') or (q.status in ('PROCESSING','UNKNOWN','WAITING','HELD','RETRY')
 and not exists(select from migration_item dropped where dropped.member_id=m.member_id and dropped.item_id=q.item_id
 and dropped.status='EXCLUDED' and (
 (q.purpose='PASS' and q.status='HELD' and q.reason_code in ('ITG_TERMS_UNSUPPORTED','ITG_PASS_OWNED_BY_OTHER','ITG_PASS_WITHDRAWAL_PENDING'))
 or (q.purpose='RENTAL' and q.status='RETRY' and q.reason_code='ITG_RENTAL_COPY_PENDING'))))))
 and not exists(select from migration_item i where i.member_id=m.member_id and i.status not in ('CONFIRMED','EXCLUDED'))
 """;

    public List<String> pendingUsers() {
        return db.sql("(select o.user_id " + SOURCE + """
 and (i.status in ('WAITING','RETRY') or (i.status='PROCESSING' and i.updated_at<now()-interval '5 minutes'))
 group by o.user_id order by min(i.updated_at),o.user_id limit 100) union (select distinct o.user_id
 """ + COMPLETABLE + " order by o.user_id limit 100)")
                .param(payment.isPresent())
                .query(String.class)
                .list();
    }

    public void execute(String user) {
        var ids = db.sql("select i.import_item_id " + SOURCE + """
 and o.user_id=? and i.status in ('WAITING','PROCESSING','RETRY')
 order by a.kind,case when a.kind='PASS' and t.normalized_data->>'used'='true' then 0 else 1 end,
 nullif(t.normalized_data->>'expiresAt','')::timestamptz nulls last,a.source_system_id collate "C",a.source_item_id collate "C"
 """)
                .params(payment.isPresent(), user)
                .query(String.class)
                .list();
        boolean passBlocked = false;
        for (var id : ids) {
            boolean skip = passBlocked;
            var work = Objects.requireNonNull(tx.execute(t -> {
                lockOrigins(user);
                return prepare(id, user, skip);
            }));
            if (work.isEmpty()) continue;
            var w = work.get();
            JsonNode response;
            try {
                response = switch (w.item.kind) {
                    case "PASS" -> billing.send(w.id, w.body);
                    case "WALLET" -> mileage.send(w.id, w.body);
                    case "RENTAL" -> rental.send(w.id, w.body);
                    case "PAYMENT" -> payment.orElseThrow().send(w.id, w.body);
                    default -> throw new IllegalArgumentException("권리 종류");
                };
            } catch (RuntimeException e) {
                if (e instanceof com.moduta.common.core.error.RemoteCallException remote
                        && !remote.isNoResponse()
                        && Objects.requireNonNull(remote.getStatus()) < 500) {
                    String code = Objects.toString(remote.getCode(), "");
                    String reason = (w.item.kind.equals("WALLET")
                                            && Integer.valueOf(400).equals(remote.getStatus()))
                                    || code.contains("CONFLICT")
                                    || code.contains("MISMATCH")
                            ? "ITG_TRANSFER_CONFLICT"
                            : code.contains("TERMS") ? "ITG_TERMS_UNSUPPORTED" : "ITG_TRANSFER_BLOCKED";
                    tx.executeWithoutResult(t -> stop(w, reason, false));
                    continue;
                }
                tx.executeWithoutResult(t -> {
                    if (db.sql(
                                            "update transfer_request set status='UNKNOWN',updated_at=clock_timestamp() where request_id=? and attempt_no=? and status='PROCESSING'")
                                    .params(w.id, w.attempt)
                                    .update()
                            == 1) {
                        if (unanswered(w) == 11) alerts.exhausted(w.id, w.item.kind, "ITG_TRANSFER_TIMEOUT");
                        db.sql("update migration_item set status='RETRY' where import_item_id=?")
                                .param(id)
                                .update();
                    }
                });
                if (w.item.kind.equals("PASS")) passBlocked = true;
                continue;
            }
            var data = response.path("data");
            try {
                var saved = compare(w, data);
                tx.executeWithoutResult(t -> {
                    lockOrigins(user);
                    record(w, saved, data);
                });
            } catch (IllegalArgumentException | java.time.DateTimeException e) {
                tx.executeWithoutResult(t -> {
                    lockOrigins(user);
                    hold(w, data);
                });
                if (w.item.kind.equals("PASS")) passBlocked = true;
            }
        }
        if (ids.isEmpty())
            tx.executeWithoutResult(t -> {
                lockOrigins(user);
                complete(user);
            });
    }

    // 탈퇴 처리 중 거절 응답을 받으면 연속 무응답 횟수를 초기화한다.
    private int unanswered(Transfer w) {
        return w.attempt
                - db.sql("select " + lastRejectionAttempt("?"))
                        .param(w.id)
                        .query(Integer.class)
                        .single();
    }

    // 탈퇴 확정과 같은 순서로 원천을 먼저 잠근다. 외부 전송 중에는 잠금을 유지하지 않는다.
    private void lockOrigins(String user) {
        db.sql(
                        "select origin_id from member_origin where user_id=? and terminated_at is null order by origin_id for update")
                .param(user)
                .query(String.class)
                .list();
    }

    private void complete(String user) {
        db.sql(
                        "update migration_member set status='COMPLETED',compared_at=clock_timestamp() where status in ('KEEPING','APPLYING','COMPARING') and member_id in (select m.member_id "
                                + COMPLETABLE + " and o.user_id=? for update of m,o)")
                .param(user)
                .update();
    }

    private Optional<Transfer> prepare(String id, String user, boolean skip) {
        var result = db.sql(
                        """
 select i.import_item_id,m.member_id,m.origin_id,i.item_id,a.kind,o.user_id,b.legacy_org_id,a.source_system_id,a.source_item_id,q.request_id,b.source_version,b.migration_id,b.closure_id,b.closed_at,t.normalized_data::text
 """ + SOURCE
                                + " and i.import_item_id=? and o.user_id=? and i.status in ('WAITING','RETRY','PROCESSING') for update of i,m,o")
                .params(payment.isPresent(), id, user)
                .query((r, n) -> new Item(
                        r.getString(1),
                        r.getString(2),
                        r.getString(3),
                        r.getString(4),
                        r.getString(5),
                        r.getString(6),
                        r.getString(7),
                        r.getString(8),
                        r.getString(9),
                        r.getString(10),
                        r.getString(11),
                        r.getString(12),
                        r.getString(13),
                        r.getObject(14, OffsetDateTime.class),
                        json.readTree(r.getString(15))))
                .optional();
        if (result.isEmpty()) return Optional.empty();
        var item = result.get();
        if (item.kind.equals("PASS")) {
            if (skip) return Optional.empty();
            db.sql("select pg_advisory_xact_lock(hashtext(?))")
                    .param(permission.region() + ":" + user)
                    .query((r, i) -> true)
                    .single();
            if (db.sql("select exists(" + earlierPass("?", "?") + ")")
                    .params(user, item.item, item.item)
                    .query(Boolean.class)
                    .single()) return Optional.empty();
        }
        db.sql("select pg_advisory_xact_lock(hashtext(?))")
                .param(item.item)
                .query((r, i) -> true)
                .single();
        var old = db.sql(
                        "select request_id from transfer_request where item_id=? and purpose=? and status not in ('REJECTED','ENDED')")
                .params(item.item, item.kind)
                .query(String.class)
                .optional();
        if (old.isEmpty()
                && item.kind.equals("PASS")
                && "false".equals(item.values.path("used").asString(""))
                && !item.values.path("expiresAt").asString("").isBlank()) {
            db.sql("update migration_item set status='HELD',reason_code='ITG_TERMS_UNSUPPORTED' where import_item_id=?")
                    .param(id)
                    .update();
            return Optional.empty();
        }
        if (old.isEmpty() && item.kind.equals("RENTAL")) {
            String fee = item.values.path("legacyFee").asString("");
            boolean missing = fee.isBlank();
            if (missing
                    || db.sql("""
select returned_on < (opened - interval '5 years')::date or (returned_on < (opened - interval '1 year')::date and ?)
from (select (cast(? as timestamptz) at time zone 'Asia/Seoul')::date as returned_on,(service_opened_at at time zone 'Asia/Seoul')::date opened from tenant_state where singleton_id=1) dates
""")
                            .params(fee.matches("0+"), value(item.values, "endedAt"))
                            .query(Boolean.class)
                            .single()) {
                db.sql("update migration_item set status='EXCLUDED',reason_code=? where import_item_id=?")
                        .params(missing ? "MISSING_FARE" : "OLD_RENTAL", id)
                        .update();
                finishItem(item);
                return Optional.empty();
            }
        }
        String request = old.orElseGet(() -> numbers.nextUuid().toString());
        JsonNode body;
        int attempt = 1;
        if (old.isEmpty()) {
            try {
                if (item.kind.equals("PAYMENT")) {
                    var paid = PaymentTime.parse(value(item.values, "paidAt")).at();
                    var refunded = item.values.hasNonNull("refundedAt")
                            ? PaymentTime.parse(value(item.values, "refundedAt"))
                                    .at()
                            : paid;
                    var expires = PaymentTime.expires(paid, refunded);
                    if (!java.time.Instant.now().isBefore(expires)) {
                        expirePayment(item);
                        return Optional.empty();
                    }
                }
                body = payload(item, request);
            } catch (IllegalArgumentException | java.time.DateTimeException e) {
                if (!item.kind.equals("PAYMENT")) throw e;
                db.sql(
                                "update migration_item set status='HELD',reason_code='ITG_SCHEMA_INVALID' where import_item_id=?")
                        .param(id)
                        .update();
                return Optional.empty();
            }
            String hash = ReceiveAssets.digest(json.writeValueAsBytes(body));
            db.sql("""
 insert into transfer_request(request_id,member_id,origin_id,item_id,account_request_id,purpose,request_hash,status,first_sent_at,attempt_no)
 values(?,?,?,?,?,?,?,'PROCESSING',clock_timestamp(),1)
 """)
                    .params(request, item.member, item.origin, item.item, item.account, item.kind, hash)
                    .update();
            if (item.kind.equals("PAYMENT")) {
                db.sql("insert into payment_check(request_id,expires_at) values(?,?)")
                        .params(request, expires(body).atOffset(java.time.ZoneOffset.UTC))
                        .update();
            }
            db.sql("update temporary_record set request_id=?,request_data=cast(? as jsonb) where import_item_id=?")
                    .params(request, body.toString(), id)
                    .update();
        } else {
            var prior = db.sql("select status from transfer_request where request_id=? for update")
                    .param(request)
                    .query(String.class)
                    .single();
            boolean canceled = prior.equals("HELD") && isWithdrawalCanceled(request);
            if (prior.equals("HELD") && !canceled) {
                db.sql(
                                "update migration_item set status='HELD',reason_code=coalesce((select reason_code from transfer_request where request_id=?),'ITG_TRANSFER_BLOCKED') where import_item_id=?")
                        .params(request, id)
                        .update();
                return Optional.empty();
            }
            if (prior.equals("STORED")) {
                if (item.kind.equals("WALLET")
                        && !db.sql("select exists(select from wallet_progress where sent_hash=? and item_id=?)")
                                .params(walletHash(item.values), item.item)
                                .query(Boolean.class)
                                .single()) {
                    db.sql(
                                    "update migration_item set status='HELD',reason_code='ITG_WALLET_HELD' where import_item_id=?")
                            .param(id)
                            .update();
                } else confirm(item);
                return Optional.empty();
            }
            var original = db.sql(
                            "select request_data::text from temporary_record where request_id=? and request_data is not null")
                    .param(request)
                    .query(String.class)
                    .optional();
            if (original.isEmpty()) return Optional.empty();
            body = json.readTree(original.get());
            if (!user.equals(body.path("userId").asString(""))) return Optional.empty();
            if (item.kind.equals("PAYMENT")
                    && (!java.time.Instant.now().isBefore(expires(body))
                            || !item.org.equals(body.path("legacyOrgId").asString("")))) return Optional.empty();
            if (canceled && !isSameContent(item, request, body)) {
                db.sql(
                                "update migration_item set status='HELD',reason_code='ITG_TRANSFER_CONFLICT' where import_item_id=?")
                        .param(id)
                        .update();
                return Optional.empty();
            }
            if (canceled)
                db.sql(
                                "update pass_rejection set retried_at=clock_timestamp() where request_id=? and notice_id is not null and retried_at is null")
                        .param(request)
                        .update();
            var retry =
                    db.sql("""
update transfer_request set attempt_no=attempt_no+1,status='PROCESSING',reason_code=null where request_id=?
 and (status in ('UNKNOWN','RETRY') or (status='HELD' and ?) or (status='PROCESSING' and updated_at<now()-interval '5 minutes')) returning attempt_no
 """).params(request, canceled).query(Integer.class).optional();
            if (retry.isEmpty()) return Optional.empty();
            attempt = retry.get();
        }
        db.sql("update migration_item set status='PROCESSING' where import_item_id=?")
                .param(id)
                .update();
        db.sql("update migration_member set status='APPLYING' where member_id=?")
                .param(item.member)
                .update();
        return Optional.of(new Transfer(request, item, body, attempt));
    }

    private boolean isWithdrawalCanceled(String request) {
        return db.sql(
                        "select exists(select from transfer_request q where q.request_id=? and q.reason_code='ITG_PASS_WITHDRAWAL_PENDING' and exists("
                                + canceledRejection("q") + "))")
                .param(request)
                .query(Boolean.class)
                .single();
    }

    // 저장되지 않은 것을 아는 건이므로 정정으로 달라진 이용권을 옛 내용으로 발급하지 않는다.
    private boolean isSameContent(Item item, String request, JsonNode sent) {
        try {
            return json.readTree(payload(item, request).toString()).equals(sent);
        } catch (IllegalArgumentException | java.time.DateTimeException e) {
            return false;
        }
    }

    private static java.time.Instant expires(JsonNode body) {
        var paid = OffsetDateTime.parse(value(body, "closedAt"));
        return PaymentTime.expires(
                paid,
                body.hasNonNull("refundCompletedAt") ? OffsetDateTime.parse(value(body, "refundCompletedAt")) : paid);
    }

    private JsonNode payload(Item i, String id) {
        var v = i.values;
        var body = json.createObjectNode().put("userId", i.user).put("tenantId", permission.region());
        switch (i.kind) {
            case "PAYMENT" -> {
                String method = value(v, "paymentMethod");
                String type = payment.orElseThrow()
                        .methodType(i.system, method)
                        .filter(t -> t.matches("[A-Z0-9_]{1,20}"))
                        .orElseThrow(IllegalArgumentException::new);
                body.put("reflectRequestId", id)
                        .put("legacyOrgId", i.org)
                        .put("sourceSystemId", i.system)
                        .put("legacyPaymentId", i.code)
                        .put("productName", value(v, "productName"))
                        .put("legacyMethod", method)
                        .put("methodType", type)
                        .put("amount", Integer.parseInt(value(v, "paidAmount")))
                        .put(
                                "closedAt",
                                PaymentTime.parse(value(v, "paidAt"))
                                        .at()
                                        .format(java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME))
                        .put(
                                "closedAtPrecision",
                                PaymentTime.parse(value(v, "paidAt")).precision());
                if (v.hasNonNull("legacyPassId")) body.put("sourcePassId", value(v, "legacyPassId"));
                if (v.hasNonNull("refundedAt") || v.hasNonNull("refundAmount"))
                    body.put(
                                    "refundCompletedAt",
                                    PaymentTime.parse(value(v, "refundedAt"))
                                            .at()
                                            .format(java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME))
                            .put(
                                    "refundCompletedAtPrecision",
                                    PaymentTime.parse(value(v, "refundedAt")).precision())
                            .put("refundAmount", Integer.parseInt(value(v, "refundAmount")));
            }
            case "PASS" -> {
                String state = value(v, "passStatus");
                check(Set.of("ACTIVE", "EXPIRED", "CANCELED", "REFUNDED").contains(state));
                boolean used = v.path("used").asString("").equals("true");
                body.put("successionRequestId", id)
                        .put("sourceSystemId", i.system)
                        .put("sourcePassId", i.code)
                        .put("productName", value(v, "productName"))
                        .put("isUsed", used)
                        .put("rideMinutes", Integer.parseInt(value(v, "minutesPerUse")))
                        .put("validDays", Integer.parseInt(value(v, "validDays")))
                        .put("sourceStatus", state);
                if (v.hasNonNull("unsupportedConditions")) {
                    var conditions = v.path("unsupportedConditions");
                    var list = body.putArray("unsupportedConditions");
                    if (conditions.isArray()) {
                        for (var option : conditions) {
                            check(option.isString() && !option.asString().isBlank());
                            list.add(option);
                        }
                    } else if (!conditions.asString("").isBlank()) {
                        String raw = conditions.asString().strip();
                        if (raw.startsWith("[")) {
                            try {
                                var options = json.readTree(raw);
                                check(options.isArray());
                                for (var option : options) {
                                    check(option.isString()
                                            && !option.asString().isBlank());
                                    list.add(option);
                                }
                            } catch (tools.jackson.core.JacksonException bad) {
                                throw new IllegalArgumentException("이용권 조건 형식", bad);
                            }
                        } else list.add(raw);
                    }
                    if (list.isEmpty()) body.remove("unsupportedConditions");
                }
                if (used)
                    body.put("sourceStartedAt", value(v, "startedAt")).put("sourceExpiresAt", value(v, "expiresAt"));
            }
            case "RENTAL" -> {
                check(i.code.length() <= 80
                        && Set.of("RETURNED", "ADMIN_RETURN", "THEFT_CONVERTED", "THEFT_REPORTED", "ADMIN_CLOSED")
                                .contains(value(v, "endReason")));
                body.put("reflectRequestId", id).put("legacyOrgId", i.org).put("legacyRentalId", i.code);
                for (String key :
                        List.of("bikeNo", "rentStationId", "returnStationId", "startedAt", "endedAt", "endReason"))
                    body.put(key, value(v, key));
                if (v.has("legacyFee"))
                    body.put("legacyFee", Long.parseLong(value(v, "legacyFee")))
                            .put("legacyFeeUnit", value(v, "legacyFeeUnit"));
            }
            case "WALLET" -> {
                body.put("requestId", id)
                        .put("legacyOrgId", i.org)
                        .put("sourceSystemId", i.system)
                        .put("closureRef", i.closure)
                        .put("closureConfirmedAt", i.closed.toString())
                        .put("sourceVersion", i.version)
                        .put("versionNo", 0)
                        .put("migrationRef", i.batch)
                        .put("accountRequestId", i.account)
                        .put("sourceRecordId", value(v, "sourceRecordId"))
                        .put("walletId", i.code)
                        .put("walletUnit", "POINT")
                        .put("sourceAmount", value(v, "sourceAmount"));
                if (v.hasNonNull("walletSeq")) body.put("walletSeq", value(v, "walletSeq"));
            }
            default -> throw new IllegalArgumentException();
        }
        return body;
    }

    private static Saved comparePayment(String request, JsonNode body, JsonNode data) {
        String result = value(data, "outcome");
        check(request.equals(value(data, "reflectRequestId"))
                && Set.of("SAVED", "LINKED").contains(result)
                && !data.hasNonNull("rejectReason")
                && result.equals("LINKED") == data.hasNonNull("firstReflectRequestId"));
        var saved = data.path("saved");
        OffsetDateTime.parse(value(saved, "savedAt"));
        for (String name : body.propertyNames()) {
            if (name.equals("reflectRequestId")) continue;
            if (result.equals("LINKED") && name.equals("tenantId")) {
                check(value(saved, name).matches("[0-9]{3}"));
                continue;
            }
            if (name.equals("closedAt") || name.equals("refundCompletedAt")) {
                check(OffsetDateTime.parse(value(body, name)).isEqual(OffsetDateTime.parse(value(saved, name))));
            } else check(body.path(name).equals(saved.path(name)));
        }
        for (String name : List.of("sourcePassId", "refundCompletedAt", "refundCompletedAtPrecision", "refundAmount"))
            check(body.hasNonNull(name) == saved.hasNonNull(name));
        String first = result.equals("LINKED") ? value(data, "firstReflectRequestId") : "";
        check(!request.equals(first));
        return new Saved(value(data, "paymentId"), "", first);
    }

    private String paymentEvidence(JsonNode data) {
        var saved = data.path("saved");
        check(saved.isObject());
        var fields = new java.util.TreeMap<String, JsonNode>();
        for (String name : saved.propertyNames()) fields.put(name, saved.path(name));
        return ReceiveAssets.digest(json.writeValueAsBytes(List.of(value(data, "paymentId"), fields)));
    }

    private record LinkedCheck(String id, String first, OffsetDateTime lease) {}

    // 같은 지역의 최초 번호만 별도로 대조한다. 보조 조회가 실패해도 저장 증빙은 유지한다.
    private void checkLinkedPayments() {
        var checks = db.sql("""
            with due as (
             select c.request_id,r.first_request_ref from payment_check c join transfer_request r using(request_id)
             where c.linked_hash is not null and c.checked_hash is null and c.next_check_at<=now()
             and r.purpose='PAYMENT' and r.status='STORED' and r.first_request_ref is not null
             order by c.next_check_at,c.request_id limit 20 for update of c skip locked
            )
            update payment_check c set next_check_at=clock_timestamp()+interval '5 minutes'
            from due d where c.request_id=d.request_id returning c.request_id,d.first_request_ref,c.next_check_at
            """)
                .query((r, n) -> new LinkedCheck(r.getString(1), r.getString(2), r.getObject(3, OffsetDateTime.class)))
                .list();
        for (var c : checks) {
            String hash;
            try {
                var rows = payment.orElseThrow()
                        .find(permission.region(), c.first)
                        .path("data")
                        .path("items");
                check(rows.isArray() && rows.size() == 1);
                var row = rows.path(0);
                check(c.first.equals(value(row, "reflectRequestId")) && "SAVED".equals(value(row, "outcome")));
                hash = paymentEvidence(row);
            } catch (RuntimeException unavailable) {
                failedPaymentCheck(c.id, c.lease);
                continue;
            }
            db.sql(
                            "update payment_check set checked_hash=?, failures=0 where request_id=? and next_check_at=? and checked_hash is null")
                    .params(hash, c.id, c.lease)
                    .update();
        }
    }

    private void failedPaymentCheck(String id, OffsetDateTime lease) {
        tx.executeWithoutResult(t -> {
            int failures = db.sql(
                            "update payment_check set failures=failures+1 where request_id=? and next_check_at=? returning failures")
                    .params(id, lease)
                    .query(Integer.class)
                    .optional()
                    .orElse(0);
            if (failures >= 11) alerts.exhausted(id, "PAYMENT", "ITG_TRANSFER_TIMEOUT");
        });
    }

    private record PendingPayment(
            String request,
            int attempt,
            String item,
            String member,
            JsonNode body,
            OffsetDateTime lease,
            boolean canClose) {}

    /** 운영 종료 또는 결제 만료 뒤에는 API-PAY-16 조회만 허용한다. */
    public void checkPayments() {
        if (payment.isEmpty()) return;
        var pending = db.sql("""
 with due as (
 select c.request_id,t.import_item_id,t.member_id,t.request_data,r.attempt_no
 from payment_check c join transfer_request r using(request_id)
 join temporary_record t using(request_id) cross join tenant_state s
 where s.singleton_id=1 and r.purpose='PAYMENT' and r.first_sent_at is not null
 and (r.status in ('UNKNOWN','RETRY') or (r.status='PROCESSING' and r.updated_at<now()-interval '5 minutes'))
 and (s.status='ENDED' or now()>=c.expires_at
      or now()>=coalesce(t.expires_at,member_deadline(r.origin_id,s.service_opened_at))) and c.next_check_at<=now()
 and t.request_data is not null
 order by c.next_check_at,c.request_id limit 20 for update of c skip locked
 )
 update payment_check c set next_check_at=clock_timestamp()+interval '5 minutes'
 from due d where c.request_id=d.request_id
 returning c.request_id,d.attempt_no,d.import_item_id,d.member_id,d.request_data::text,c.next_check_at,statement_timestamp()>=c.expires_at+interval '24 hours'
 """)
                .query((r, n) -> new PendingPayment(
                        r.getString(1),
                        r.getInt(2),
                        r.getString(3),
                        r.getString(4),
                        json.readTree(r.getString(5)),
                        r.getObject(6, OffsetDateTime.class),
                        r.getBoolean(7)))
                .list();
        for (var p : pending) {
            try {
                String tenant = permission.region();
                check(tenant.equals(value(p.body, "tenantId")) && p.request.equals(value(p.body, "reflectRequestId")));
                var items = payment.orElseThrow()
                        .find(tenant, p.request)
                        .path("data")
                        .path("items");
                check(items.isArray() && items.size() == 1);
                var row = items.path(0);
                check(p.request.equals(value(row, "reflectRequestId")));
                boolean none = "NONE".equals(value(row, "outcome"));
                if (none) check(!row.hasNonNull("saved") && !row.hasNonNull("paymentId"));
                else check("SAVED".equals(value(row, "outcome")));
                String reference = none ? "" : comparePayment(p.request, p.body, row).reference;
                tx.executeWithoutResult(t -> finishPaymentCheck(p, row, reference));
            } catch (RuntimeException failure) {
                failedPaymentCheck(p.request, p.lease);
            }
        }
        checkLinkedPayments();
    }

    private void finishPaymentCheck(PendingPayment p, JsonNode row, String reference) {
        boolean none = reference.isEmpty();
        int claimed = db.sql(
                        "update payment_check set failures=0,next_check_at=now()+interval '1 hour' where request_id=? and next_check_at=?")
                .params(p.request, p.lease)
                .update();
        if (claimed != 1 || (none && !p.canClose)) return;
        if (db.sql("""
 update transfer_request set status=?,reason_code=nullif(?,''),responded_at=clock_timestamp(),finalized_at=clock_timestamp(),
 result_ref=nullif(?,''),result_hash=? where request_id=? and purpose='PAYMENT' and attempt_no=? and status in ('PROCESSING','RETRY','UNKNOWN')
 """)
                        .params(
                                none ? "ENDED" : "STORED",
                                none ? "RETENTION_EXPIRED" : "",
                                reference,
                                ReceiveAssets.digest(json.writeValueAsBytes(row)),
                                p.request,
                                p.attempt)
                        .update()
                != 1) return;
        check(db.sql(
                                "update migration_item set status=?,reason_code=nullif(?,''),compared_at=clock_timestamp() where import_item_id=? and status in ('RETRY','PROCESSING')")
                        .params(none ? "EXCLUDED" : "CONFIRMED", none ? "OLD_PAYMENT" : "", p.item)
                        .update()
                == 1);
        // 정정판에서 같은 원천의 동일한 결제만 함께 확정한다. 변경된 본문은 별도 확인한다.
        var revisions = db.sql("""
update migration_item i set status=case when t.normalized_data=old.normalized_data then ? else 'HELD' end,
 reason_code=case when t.normalized_data=old.normalized_data then nullif(?,'') else 'ITG_TRANSFER_CONFLICT' end,
 compared_at=case when t.normalized_data=old.normalized_data then clock_timestamp() end
from temporary_record old, temporary_record t, migration_member m, migration b, transfer_request r
where old.request_id=r.request_id and r.request_id=? and t.import_item_id=i.import_item_id and t.request_id is null
and i.item_id=r.item_id and i.member_id=m.member_id and m.origin_id=r.origin_id and i.member_id<>r.member_id
and b.migration_id=m.migration_id and b.phase='FINAL' and b.is_current and b.status='VERIFIED' and b.revoked_at is null
and i.status in ('WAITING','PROCESSING','RETRY') and m.status in ('KEEPING','APPLYING','COMPARING') and m.transfer_refused_at is null
returning i.member_id,i.import_item_id,i.status
""")
                .params(none ? "EXCLUDED" : "CONFIRMED", none ? "OLD_PAYMENT" : "", p.request)
                .query((rs, index) -> new Revision(rs.getString(1), rs.getString(2), rs.getString(3)))
                .list();
        for (var revision : revisions) {
            if ("HELD".equals(revision.status)) continue;
            check(db.sql("delete from temporary_record where import_item_id=? and request_id is null")
                            .param(revision.item)
                            .update()
                    == 1);
            finishCheckedMember(revision.member);
        }
        check(db.sql("delete from temporary_record where request_id=? and import_item_id=?")
                        .params(p.request, p.item)
                        .update()
                == 1);
        finishCheckedMember(p.member);
    }

    private record Revision(String member, String item, String status) {}

    private void finishCheckedMember(String member) {
        db.sql("""
 update migration_member m set status='COMPLETED',compared_at=clock_timestamp()
 where m.member_id=? and m.status in ('KEEPING','APPLYING','COMPARING') and not exists(select from migration_item i where i.member_id=m.member_id and i.status not in ('CONFIRMED','EXCLUDED'))
 """).param(member).update();
    }

    private Saved compare(Transfer w, JsonNode data) {
        String result = value(data, "outcome");
        switch (w.item.kind) {
            case "PAYMENT" -> {
                return comparePayment(w.id, w.body, data);
            }
            case "PASS" -> {
                check(w.id.equals(value(data, "successionRequestId")) && result.equals("STORED"));
                String state = value(data, "initialState");
                check(Set.of("ISSUED", "WAITING", "EXPIRED").contains(state));
                return new Saved(
                        value(data, "successionId"),
                        state,
                        data.path("firstSuccessionRequestId").asString(""));
            }
            case "RENTAL" -> {
                check(w.id.equals(value(data, "reflectRequestId"))
                        && Set.of("SAVED", "LINKED").contains(result));
                var actual = data.path("saved");
                for (var key : w.body.propertyNames()) {
                    if (key.equals("reflectRequestId")) continue;
                    if (key.equals("startedAt") || key.equals("endedAt"))
                        check(OffsetDateTime.parse(value(actual, key))
                                .isEqual(OffsetDateTime.parse(value(w.body, key))));
                    else check(value(actual, key).equals(value(w.body, key)));
                }
                check(actual.hasNonNull("legacyFee") == w.body.hasNonNull("legacyFee")
                        && actual.hasNonNull("legacyFeeUnit") == w.body.hasNonNull("legacyFeeUnit"));
                return new Saved(value(data, "historyId"), "", "");
            }
            case "WALLET" -> {
                check(w.id.equals(value(data, "requestId"))
                        && Set.of("STORED", "LINKED").contains(result));
                for (String field : List.of("sourceRecordId", "walletUnit", "userId"))
                    check(value(data, field).equals(value(w.body, field)));
                BigDecimal expected = new BigDecimal(value(w.body, "sourceAmount"));
                check(expected.compareTo(new BigDecimal(value(data, "sourceAmount"))) == 0
                        && value(data, "conversionRule").equals("V1")
                        && data.path("initialPoints").isIntegralNumber()
                        && expected.toBigInteger()
                                .equals(data.path("initialPoints").bigIntegerValue()));
                if (result.equals("LINKED")) value(data, "firstRequestId");
                if (expected.compareTo(BigDecimal.ONE) >= 0)
                    check(new BigDecimal(value(data, "availableAfter"))
                                    .subtract(new BigDecimal(value(data, "availableBefore")))
                                    .compareTo(new BigDecimal(expected.toBigInteger()))
                            == 0);
                return new Saved(
                        value(data, "migrationId"),
                        "",
                        data.path("firstRequestId").asString(""));
            }
            default -> throw new IllegalArgumentException();
        }
    }

    private boolean stop(Transfer w, String reason, boolean rejected) {
        if (db.sql(
                                "update transfer_request set status=?,reason_code=?,responded_at=clock_timestamp(),finalized_at=case when ? then clock_timestamp() end where request_id=? and attempt_no=? and status='PROCESSING'")
                        .params(rejected ? "REJECTED" : "HELD", reason, rejected, w.id, w.attempt)
                        .update()
                != 1) return false;
        db.sql("update migration_item set status='HELD',reason_code=? where import_item_id=?")
                .params(reason, w.item.id)
                .update();
        closeRejection(w, reason);
        return true;
    }

    // 다시 보낸 거절에 다음 응답의 결과를 한 번만 남긴다.
    private void closeRejection(Transfer w, String result) {
        if (!w.item.kind.equals("PASS")) return;
        db.sql(
                        "update pass_rejection set retry_result=? where request_id=? and retried_at is not null and retry_result is null")
                .params(result, w.id)
                .update();
    }

    private void hold(Transfer w, JsonNode data) {
        String outcome = data.path("outcome").asString("");
        String reason = data.path(outcome.equals("HELD") ? "holdReason" : "rejectReason")
                .asString(data.path("reason").asString(outcome));
        String key = switch (w.item.kind) {
            case "PASS" -> "successionRequestId";
            case "RENTAL", "PAYMENT" -> "reflectRequestId";
            default -> "requestId";
        };
        if (!w.id.equals(data.path(key).asString(""))) {
            stop(w, "ITG_TRANSFER_RESULT_INVALID", false);
            return;
        }
        if (w.item.kind.equals("PAYMENT")) {
            boolean expired = outcome.equals("REJECTED")
                    && reason.equals("RETENTION_EXPIRED")
                    && !data.hasNonNull("paymentId")
                    && !data.hasNonNull("saved")
                    && !data.hasNonNull("firstReflectRequestId");
            if (expired) {
                if (db.sql(
                                        "update transfer_request set status='REJECTED',reason_code='RETENTION_EXPIRED',responded_at=clock_timestamp(),finalized_at=clock_timestamp() where request_id=? and attempt_no=? and status='PROCESSING'")
                                .params(w.id, w.attempt)
                                .update()
                        == 1) expirePayment(w.item);
            } else stop(w, "ITG_TRANSFER_RESULT_INVALID", false);
            return;
        }
        if (w.item.kind.equals("RENTAL") && outcome.equals("HELD")) {
            if (db.sql(
                                    "update transfer_request set status='RETRY',reason_code='ITG_RENTAL_COPY_PENDING',responded_at=clock_timestamp() where request_id=? and attempt_no=? and status='PROCESSING'")
                            .params(w.id, w.attempt)
                            .update()
                    == 1)
                db.sql(
                                "update migration_item set status='RETRY',reason_code='ITG_RENTAL_COPY_PENDING' where import_item_id=?")
                        .param(w.item.id)
                        .update();
            return;
        }
        if (w.item.kind.equals("PASS") && (data.hasNonNull("successionId") || data.hasNonNull("initialState"))) {
            stop(w, "ITG_TRANSFER_RESULT_INVALID", false);
            return;
        }
        if (w.item.kind.equals("PASS")
                && outcome.equals("WITHDRAWING")
                && !data.path("withdrawalRequestId").asString("").isBlank()) {
            if (stop(w, "ITG_PASS_WITHDRAWAL_PENDING", false)) {
                db.sql(
                                "insert into pass_rejection(rejection_id,request_id,attempt_no,user_id,withdrawal_id,rejected_at) values(?,?,?,?,?,clock_timestamp())")
                        .params(
                                numbers.nextUuid().toString(),
                                w.id,
                                w.attempt,
                                w.item.user,
                                value(data, "withdrawalRequestId"))
                        .update();
                CancelWithdrawal.reserve(db, w.item.user, value(data, "withdrawalRequestId"));
            }
            return;
        }
        stop(
                w,
                switch (reason) {
                    case "INVALID_TERMS", "UNSUPPORTED_CONDITION" -> "ITG_TERMS_UNSUPPORTED";
                    case "OWNED_BY_OTHER" ->
                        w.item.kind.equals("PASS") && outcome.equals("HELD")
                                ? "ITG_PASS_OWNED_BY_OTHER"
                                : "ITG_TRANSFER_CONFLICT";
                    case "ORIGIN_CONFLICT" -> "ITG_TRANSFER_CONFLICT";
                    default -> "ITG_TRANSFER_RESULT_INVALID";
                },
                outcome.equals("REJECTED"));
    }

    private void record(Transfer w, Saved result, JsonNode data) {
        if (db.sql("""
 update transfer_request set status='STORED',responded_at=clock_timestamp(),finalized_at=clock_timestamp(),result_ref=?,result_hash=?,pass_result=nullif(?,''),first_request_ref=nullif(nullif(?,''),request_id),original_expires_at=cast(nullif(?,'') as timestamptz) where request_id=? and attempt_no=? and status='PROCESSING'
 """)
                        .params(
                                result.reference,
                                ReceiveAssets.digest(json.writeValueAsBytes(data)),
                                result.pass,
                                result.first,
                                result.pass.equals("EXPIRED")
                                        ? w.body.path("sourceExpiresAt").asString("")
                                        : "",
                                w.id,
                                w.attempt)
                        .update()
                == 0) return;
        closeRejection(w, "STORED");
        if (w.item.kind.equals("PAYMENT")
                && !result.first.isEmpty()
                && value(w.body, "tenantId").equals(value(data.path("saved"), "tenantId"))) {
            check(db.sql(
                                    "update payment_check set linked_hash=?, failures=0, next_check_at=clock_timestamp() where request_id=?")
                            .params(paymentEvidence(data), w.id)
                            .update()
                    == 1);
        }
        if (w.item.kind.equals("WALLET"))
            db.sql(
                            "insert into wallet_progress(item_id,first_request_id,verified_version,accepted_version,applied_version,sent_hash) values(?,?,0,0,0,?)")
                    .params(w.item.item, w.id, walletHash(w.body))
                    .update();
        if (w.item.kind.equals("WALLET")
                && (!w.item.values.path("sourceAmount").equals(w.body.path("sourceAmount"))
                        || !w.item.values.path("sourceRecordId").equals(w.body.path("sourceRecordId")))) {
            db.sql("update migration_item set status='HELD',reason_code='ITG_WALLET_HELD' where import_item_id=?")
                    .param(w.item.id)
                    .update();
            return;
        }
        confirm(w.item);
    }

    private void confirm(Item item) {
        db.sql("update migration_item set status='CONFIRMED',compared_at=clock_timestamp() where import_item_id=?")
                .param(item.id)
                .update();
        finishItem(item);
    }

    private String walletHash(JsonNode body) {
        return ReceiveAssets.digest(
                json.writeValueAsBytes(List.of(value(body, "sourceRecordId"), value(body, "sourceAmount"))));
    }

    private void expirePayment(Item item) {
        db.sql("update migration_item set status='EXCLUDED',reason_code='OLD_PAYMENT' where import_item_id=?")
                .param(item.id)
                .update();
        finishItem(item);
    }

    private void finishItem(Item item) {
        db.sql("delete from temporary_record where import_item_id=?")
                .param(item.id)
                .update();
        complete(item.user);
    }
}
