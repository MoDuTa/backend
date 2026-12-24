package com.moduta.policy.application.terms;

import static com.moduta.policy.domain.PolicyError.*;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.policy.config.NoticePeriods;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-POL-05 플랫폼 약관 등록·예약 관리. 검토와 저장은 같은 일정 검사를 거친다. */
@Service
@RequiredArgsConstructor
public class TermsChanges {
    private final JdbcClient jdbc;
    private final Clock clock;
    private final BusinessNumbers numbers;
    private final TermsLedger ledger;
    private final NoticePeriods noticePeriods;

    public record Follow(
            String reservationId,
            String body,
            @Nullable String summary,
            @Nullable String changeKind,
            @Nullable Instant effectiveAt) {}

    public record Command(
            String action,
            @Nullable String baseVersionId,
            @Nullable Long baseChangeNo,
            @Nullable String targetReservationId,
            @Nullable Instant effectiveAt,
            @Nullable String changeKind,
            @Nullable String body,
            @Nullable String summary,
            @Nullable List<Follow> followUps) {}

    record Plan(String reservation, String version, String body, String summary, String kind, Instant at) {}

    record Step(
            String outcome,
            Plan plan,
            String previous,
            boolean confirm,
            @Nullable Instant minimum) {}

    public record Conflict(String conflictType, @Nullable String reservationId) {}

    private static final String NEW = "REGISTER", CANCEL = "CANCEL";

    private static boolean blank(@Nullable String s) {
        return s == null || s.isBlank();
    }

    @Transactional
    public Map<String, Object> execute(Command c, String actor, boolean save) {
        if (c.action() == null
                || !c.action().matches("REGISTER|ADD|REPLACE|CANCEL")
                || NEW.equals(c.action()) != (c.targetReservationId() == null)
                || (!CANCEL.equals(c.action()) && (blank(c.body()) || blank(c.summary()))))
            throw POL_INVALID_INPUT.failure();
        jdbc.sql("SELECT pg_advisory_xact_lock(24017,0)").query().singleRow();
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        // 현재 원문과 예약을 같은 시각으로 나눠 시행 경계에서 한 버전을 두 번 읽지 않는다.
        var base = jdbc.sql("""
            SELECT version_id,body FROM document_version
            WHERE tenant_id IS NULL AND cancelled_at IS NULL AND effective_at<=?
            ORDER BY effective_at DESC, change_no DESC LIMIT 1
            """)
                .param(Timestamp.from(now))
                .query((r, n) -> new Current(r.getString("version_id"), r.getString("body")))
                .optional();
        long last = jdbc.sql("SELECT coalesce(max(change_no),0) FROM policy_change WHERE tenant_id IS NULL")
                .query(Long.class)
                .single();
        boolean first = last == 0;
        if (first != base.isEmpty()
                || !base.map(Current::version).equals(Optional.ofNullable(c.baseVersionId()))
                || !Objects.equals(first ? null : Long.valueOf(last), c.baseChangeNo()))
            throw POL_BASE_CHANGED.failure();
        if (first && (!NEW.equals(c.action()) || c.changeKind() != null)) throw POL_INVALID_INPUT.failure();
        var plans = jdbc.sql(
                        "SELECT * FROM document_version WHERE tenant_id IS NULL AND cancelled_at IS NULL AND effective_at>? ORDER BY effective_at")
                .param(Timestamp.from(now))
                .query((r, n) -> new Plan(
                        r.getString("reservation_id"),
                        r.getString("version_id"),
                        r.getString("body"),
                        r.getString("summary"),
                        r.getString("change_kind"),
                        r.getTimestamp("effective_at").toInstant()))
                .list();
        var conflicts = new ArrayList<Conflict>();
        var steps = new ArrayList<Step>();
        var target = plans.stream()
                .filter(v -> v.reservation().equals(c.targetReservationId()))
                .findFirst();
        if (!NEW.equals(c.action()) && target.isEmpty())
            conflicts.add(new Conflict("RESERVATION_INVALID", c.targetReservationId()));
        else evaluate(c, now, plans, target, steps, conflicts, base);
        if (save && !conflicts.isEmpty())
            throw switch (conflicts.getFirst().conflictType()) {
                case "RESERVATION_INVALID" -> POL_RESERVATION_INVALID.failure();
                case "FOLLOW_UP_UNCONFIRMED" -> POL_REVIEW_INCOMPLETE.failure();
                default -> POL_SCHEDULE_INVALID.failure();
            };
        steps.sort(Comparator.comparing(s -> s.plan().at()));
        if (save)
            for (var step : steps)
                if (!step.previous().isEmpty() && !step.outcome().equals("KEPT"))
                    jdbc.sql(
                                    "UPDATE document_version SET cancelled_at=?,cancel_reason=?,recorded_status='CANCELLED' WHERE version_id=? AND cancelled_at IS NULL")
                            .params(Timestamp.from(now), step.outcome(), step.previous())
                            .update();
        List<Map<String, Object>> results = new ArrayList<>();
        for (var step : steps) {
            boolean kept = step.outcome().equals("KEPT");
            if (save && !kept) ledger.record(step, ++last, actor, now);
            results.add(result(step, save, last));
        }
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("documentType", "TERMS");
        response.put("tenantId", null);
        response.put("isImmediate", first);
        response.put("lastChangeNo", last);
        response.put("results", results);
        if (!save) {
            response.put("conflicts", conflicts);
            response.put("isSavable", conflicts.isEmpty());
        }
        return response;
    }

    private record Current(String version, String body) {}

    // PostgreSQL timestamptz와 같은 마이크로초 단위로 검토와 저장 시각을 맞춘다.
    private static Instant databaseTime(Instant at) {
        return at.plusNanos(500).truncatedTo(ChronoUnit.MICROS);
    }

    // 시행일이 앞당겨지면 그 사이의 예약도 검토 대상이다. 뒤에서부터 보면 연쇄 이동도 한 번에 반영된다.
    private static Instant reviewStart(
            Instant start, List<Plan> plans, Map<String, Follow> follows, @Nullable String target) {
        for (var plan : plans.reversed()) {
            if (plan.at().isBefore(start)) break;
            if (plan.reservation().equals(target)) continue;
            var follow = follows.get(plan.reservation());
            if (follow != null && follow.effectiveAt() != null) {
                var moved = databaseTime(follow.effectiveAt());
                if (moved.isBefore(start)) start = moved;
            }
        }
        return start;
    }

    private void evaluate(
            Command c,
            Instant now,
            List<Plan> plans,
            Optional<Plan> target,
            List<Step> steps,
            List<Conflict> conflicts,
            Optional<Current> base) {
        boolean first = base.isEmpty();
        var follows = new HashMap<String, Follow>();
        if (c.followUps() != null)
            for (var f : c.followUps())
                if (f == null
                        || blank(f.reservationId())
                        || blank(f.body())
                        || follows.put(f.reservationId(), f) != null) throw POL_INVALID_INPUT.failure();
        var times = new HashSet<Instant>();
        boolean cancel = CANCEL.equals(c.action());
        if ((first || cancel) != (c.effectiveAt() == null))
            conflicts.add(new Conflict("EFFECTIVE_AT_OUT_OF_RANGE", c.targetReservationId()));
        var at = databaseTime(Objects.requireNonNullElse(c.effectiveAt(), now));
        var prior = target.map(Plan::at).orElse(at);
        var start = reviewStart(cancel || prior.isBefore(at) ? prior : at, plans, follows, c.targetReservationId());
        var previousBody = base.map(Current::body).orElse("");
        for (var plan : plans) {
            if (plan.reservation().equals(c.targetReservationId())) continue;
            if (plan.at().isBefore(start)) {
                previousBody = plan.body();
                times.add(plan.at());
                continue;
            }
            var f = follows.remove(plan.reservation());
            if (f == null) {
                conflicts.add(new Conflict("FOLLOW_UP_UNCONFIRMED", plan.reservation()));
                steps.add(new Step("KEPT", plan, plan.version(), true, null));
                continue;
            }
            var next = new Plan(
                    plan.reservation(),
                    numbers.next(),
                    f.body(),
                    Objects.requireNonNullElse(f.summary(), plan.summary()),
                    Objects.requireNonNullElse(f.changeKind(), plan.kind()),
                    databaseTime(Objects.requireNonNullElse(f.effectiveAt(), plan.at())));
            steps.add(change(next, Optional.of(plan), now, false));
        }
        for (var id : follows.keySet()) conflicts.add(new Conflict("FOLLOW_UP_UNCONFIRMED", id));
        // 대상 예약을 제외하고 조정된 일정에서 시행 직전의 유효 원문을 찾는다.
        boolean add = "ADD".equals(c.action());
        if (add) {
            String original = target.orElseThrow().body();
            String submitted = Objects.requireNonNull(c.body());
            if (!submitted.startsWith(original)
                    || submitted.substring(original.length()).isBlank()) throw POL_INVALID_INPUT.failure();
        }
        if ("REPLACE".equals(c.action()) || (add && conflicts.isEmpty())) {
            if (c.changeKind() == null || !c.changeKind().matches("GENERAL|ADVERSE")) throw POL_INVALID_INPUT.failure();
            previousBody = steps.stream()
                    .map(Step::plan)
                    .filter(p -> p.at().isBefore(at))
                    .max(Comparator.comparing(Plan::at))
                    .map(Plan::body)
                    .orElse(previousBody);
            if (previousBody.equals(c.body())) {
                // 변경을 전부 철회하려면 REPLACE 또는 CANCEL을 사용한다.
                if (add) throw POL_INVALID_INPUT.failure();
                cancel = true;
            }
        }
        if (cancel) {
            var original = target.orElseThrow();
            steps.add(new Step("CANCELLED", original, original.version(), false, null));
        } else {
            String key = first ? "" : target.map(Plan::reservation).orElseGet(numbers::next);
            var direct = new Plan(
                    key,
                    numbers.next(),
                    Objects.requireNonNull(c.body()),
                    Objects.requireNonNull(c.summary()),
                    first ? "INITIAL" : Objects.requireNonNullElse(c.changeKind(), ""),
                    at);
            steps.add(change(direct, target, now, false));
        }
        for (var step : steps) {
            if (step.outcome().equals("CANCELLED")) continue;
            var plan = step.plan();
            if (!times.add(plan.at())) conflicts.add(new Conflict("SAME_TIME_DUPLICATE", plan.reservation()));
            if (step.minimum() != null && plan.at().isBefore(step.minimum()))
                conflicts.add(new Conflict("NOTICE_PERIOD_SHORT", plan.reservation()));
            if (plan.at().isAfter(now.plus(Duration.ofDays(90))))
                conflicts.add(new Conflict("EFFECTIVE_AT_OUT_OF_RANGE", plan.reservation()));
        }
    }

    private Step change(Plan plan, Optional<Plan> old, Instant now, boolean confirm) {
        if (!plan.kind().matches("GENERAL|ADVERSE")
                && !(plan.kind().equals("INITIAL") && plan.reservation().isEmpty())) throw POL_INVALID_INPUT.failure();
        if (old.isPresent()) {
            var v = old.get();
            if (v.body().equals(plan.body())
                    && v.summary().equals(plan.summary())
                    && v.kind().equals(plan.kind())
                    && v.at().equals(plan.at())) return new Step("KEPT", v, v.version(), confirm, null);
        }
        var min = now.plus(Duration.ofDays(
                plan.kind().equals("ADVERSE") ? noticePeriods.adverseDays() : noticePeriods.generalDays()));
        return new Step(
                old.isPresent() ? "REPLACED" : "REGISTERED",
                plan,
                old.map(Plan::version).orElse(""),
                confirm,
                plan.reservation().isEmpty() ? null : min);
    }

    static String notice(Step s) {
        return switch (s.outcome()) {
            case "REPLACED" -> "REPLACE";
            case "CANCELLED" -> "REMOVE";
            case "REGISTERED" -> "PUBLISH";
            default -> "";
        };
    }

    private Map<String, Object> result(Step s, boolean save, long no) {
        var x = s.plan();
        var row = new LinkedHashMap<String, Object>();
        boolean kept = "KEPT".equals(s.outcome());
        boolean cancelled = "CANCELLED".equals(s.outcome());
        boolean initial = x.reservation().isEmpty();
        row.put("reservationId", initial || (!save && s.previous().isEmpty()) ? null : x.reservation());
        row.put("versionId", save || kept || cancelled ? x.version() : null);
        row.put("previousVersionId", s.previous().isEmpty() ? null : s.previous());
        row.put("outcome", s.outcome());
        row.put("status", initial ? "ACTIVE" : cancelled ? "CANCELLED" : "PLANNED");
        row.put("effectiveAt", x.at());
        row.put("changeKind", x.kind());
        row.put("changeNo", save && !kept ? no : null);
        row.put("noticeAction", kept || initial ? null : notice(s));
        row.put("isRenotice", "REPLACED".equals(s.outcome()));
        row.put("minEffectiveAt", s.minimum());
        row.put("needsConfirmation", s.confirm());
        row.put("changedItems", kept ? List.of() : List.of("BODY"));
        row.put("rule", null);
        row.put("products", null);
        return row;
    }
}
