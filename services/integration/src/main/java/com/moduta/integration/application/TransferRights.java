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
    // API-PAY-15. 지역별 결제 수단 매핑과 수신 서비스 배포 전에는 운영 어댑터를 등록하지 않는다.
    public interface LegacyPayment {
        // 지역별 승인된 대응표에서만 조회한다. 외부 호출 없이 동작해야 한다.
        Optional<String> methodType(String sourceSystemId, String legacyMethod);

        JsonNode send(String request, JsonNode body);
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
 (prior.status='UNKNOWN' and prior.updated_at+case prior.attempt_no when 1 then interval '1 second' when 2 then interval '5 seconds' when 3 then interval '30 seconds' else case when prior.attempt_no>10 then interval '1 hour' else interval '5 minutes' end end>clock_timestamp())))
 and (a.kind<>'PASS' or not exists(select from transfer_request p join member_origin po using(origin_id)
 where po.user_id=o.user_id and p.purpose='PASS' and p.item_id<>i.item_id and (p.status in ('PROCESSING','UNKNOWN','RETRY') or p.reason_code='ITG_PASS_WITHDRAWAL_PENDING')
 and not exists(select from migration_item held join migration_member m using(member_id) join migration b using(migration_id)
 where held.item_id=p.item_id and held.status='HELD' and held.reason_code='ITG_COMPARISON_PENDING'
 and b.is_current and b.phase='FINAL' and b.status='VERIFIED' and b.revoked_at is null)))
 and (a.kind<>'PAYMENT' or ?) and s.status='ACTIVE' and s.service_opened_at<=clock_timestamp()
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
 (q.purpose='PASS' and q.status='HELD' and q.reason_code='ITG_TERMS_UNSUPPORTED')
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
                        if (w.attempt == 11) alerts.exhausted(w.id, w.item.kind, "ITG_TRANSFER_TIMEOUT");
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
            if (db.sql("""
 select exists(select from transfer_request p join member_origin o using(origin_id)
 where o.user_id=? and p.purpose='PASS' and p.item_id<>? and (p.status in ('PROCESSING','UNKNOWN','RETRY') or p.reason_code='ITG_PASS_WITHDRAWAL_PENDING')
 and not exists(select from migration_item held join migration_member m using(member_id) join migration b using(migration_id)
 where held.item_id=p.item_id and held.status='HELD' and held.reason_code='ITG_COMPARISON_PENDING'
 and b.is_current and b.phase='FINAL' and b.status='VERIFIED' and b.revoked_at is null))
 """).params(user, item.item).query(Boolean.class).single()) return Optional.empty();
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
                    var paid = java.time.OffsetDateTime.parse(value(item.values, "paidAt"))
                            .toInstant();
                    var refunded = item.values.hasNonNull("refundedAt")
                            ? java.time.OffsetDateTime.parse(value(item.values, "refundedAt"))
                                    .toInstant()
                            : paid;
                    var expires = (paid.isAfter(refunded) ? paid : refunded)
                            .atZone(java.time.ZoneId.of("Asia/Seoul"))
                            .plusYears(5)
                            .toInstant();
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
            db.sql("update temporary_record set request_id=?,request_data=cast(? as jsonb) where import_item_id=?")
                    .params(request, body.toString(), id)
                    .update();
        } else {
            var prior = db.sql("select status from transfer_request where request_id=? for update")
                    .param(request)
                    .query(String.class)
                    .single();
            if (prior.equals("HELD")) {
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
            var retry = db.sql("""
update transfer_request set attempt_no=attempt_no+1,status='PROCESSING',reason_code=null where request_id=?
 and (status in ('UNKNOWN','RETRY') or (status='PROCESSING' and updated_at<now()-interval '5 minutes')) returning attempt_no
 """).param(request).query(Integer.class).optional();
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
                        .put("sourceSystemId", i.system)
                        .put("legacyPaymentId", i.code)
                        .put("productName", value(v, "productName"))
                        .put("legacyMethod", method)
                        .put("methodType", type)
                        .put("amount", Integer.parseInt(value(v, "paidAmount")))
                        .put(
                                "closedAt",
                                OffsetDateTime.parse(value(v, "paidAt")).toString())
                        .put("closedAtPrecision", "SECOND");
                if (v.hasNonNull("legacyPassId")) body.put("sourcePassId", value(v, "legacyPassId"));
                if (v.hasNonNull("refundedAt") || v.hasNonNull("refundAmount"))
                    body.put(
                                    "refundCompletedAt",
                                    OffsetDateTime.parse(value(v, "refundedAt")).toString())
                            .put("refundCompletedAtPrecision", "SECOND")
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

    private Saved compare(Transfer w, JsonNode data) {
        String result = value(data, "outcome");
        switch (w.item.kind) {
            case "PAYMENT" -> {
                check(w.id.equals(value(data, "reflectRequestId"))
                        && Set.of("SAVED", "LINKED").contains(result)
                        && !data.hasNonNull("rejectReason")
                        && result.equals("LINKED") == data.hasNonNull("firstReflectRequestId"));
                var saved = data.path("saved");
                OffsetDateTime.parse(value(saved, "savedAt"));
                for (String name : w.body.propertyNames()) {
                    if (name.equals("reflectRequestId")) continue;
                    if (name.equals("closedAt") || name.equals("refundCompletedAt")) {
                        check(OffsetDateTime.parse(value(w.body, name))
                                .isEqual(OffsetDateTime.parse(value(saved, name))));
                    } else check(w.body.path(name).equals(saved.path(name)));
                }
                for (String name :
                        List.of("sourcePassId", "refundCompletedAt", "refundCompletedAtPrecision", "refundAmount"))
                    check(w.body.hasNonNull(name) == saved.hasNonNull(name));
                String first = result.equals("LINKED") ? value(data, "firstReflectRequestId") : "";
                check(!w.id.equals(first));
                return new Saved(value(data, "paymentId"), "", first);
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
        return true;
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
        if (w.item.kind.equals("PASS")
                && (outcome.equals("WITHDRAWING") || reason.equals("WITHDRAWING"))
                && !data.path("withdrawalRequestId").asString("").isBlank()) {
            if (stop(w, "ITG_PASS_WITHDRAWAL_PENDING", false))
                db.sql(
                                "insert into pass_rejection(rejection_id,request_id,attempt_no,user_id,withdrawal_id,rejected_at) values(?,?,?,?,?,clock_timestamp())")
                        .params(
                                numbers.nextUuid().toString(),
                                w.id,
                                w.attempt,
                                w.item.user,
                                value(data, "withdrawalRequestId"))
                        .update();
            return;
        }
        stop(
                w,
                switch (reason) {
                    case "INVALID_TERMS", "UNSUPPORTED_CONDITION" -> "ITG_TERMS_UNSUPPORTED";
                    case "OWNED_BY_OTHER", "ORIGIN_CONFLICT" -> "ITG_TRANSFER_CONFLICT";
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
