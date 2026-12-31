package com.moduta.policy.application.operating;

import static com.moduta.policy.application.operating.OperatingChange.GROUPS;
import static com.moduta.policy.domain.MonthlyOperatingHours.*;
import static com.moduta.policy.domain.PolicyError.*;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.policy.domain.MonthlyOperatingHours;
import com.moduta.policy.domain.PolicyError;
import java.time.OffsetDateTime;
import java.util.*;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.node.ObjectNode;

/** F-POL-07·08 S1 검토와 저장에서 같은 기준으로 직접 변경과 후속 예약을 재계산한다. */
final class OperatingSchedule {
    record Conflict(String conflictType, @Nullable String reservationId) {
        PolicyError error() {
            return switch (conflictType) {
                case "RESERVATION_INVALID" -> POL_RESERVATION_INVALID;
                case "RULE_MISMATCH" -> POL_RULE_MISMATCH;
                case "FEE_OUT_OF_RANGE" -> POL_FEE_OUT_OF_RANGE;
                case "REFUND_RULE_MISSING" -> POL_REFUND_RULE_REQUIRED;
                case "FOLLOW_UP_UNCONFIRMED" -> POL_REVIEW_INCOMPLETE;
                case "PRODUCT_CODE_DUPLICATE", "PRODUCT_COUNT_OUT_OF_RANGE", "PRODUCT_CHANGE_CONFLICT" ->
                    POL_PRODUCT_CONFLICT;
                default -> POL_SCHEDULE_INVALID;
            };
        }
    }

    record Step(
            LocalVersion value,
            @Nullable LocalVersion original,
            String outcome,
            boolean confirmation,
            @Nullable OffsetDateTime minimum,
            List<String> changed) {
        @Nullable
        String notice() {
            if (value.reservationId() == null) return null;
            return switch (outcome) {
                case "REGISTERED" -> "PUBLISH";
                case "REPLACED" -> "REPLACE";
                case "CANCELLED" -> "REMOVE";
                default -> null;
            };
        }
    }

    private final OperatingChange command;
    private final OffsetDateTime now;
    private final BusinessNumbers numbers;
    private final boolean ready;
    private boolean immediate;
    private final String status;
    private final int generalDays;
    private final int adverseDays;
    private final List<Conflict> conflicts = new ArrayList<>();
    private final List<Step> steps = new ArrayList<>();
    private final Set<String> confirmations = new HashSet<>();

    OperatingSchedule(
            OperatingChange command,
            OffsetDateTime now,
            BusinessNumbers numbers,
            String status,
            int generalDays,
            int adverseDays) {
        this.command = command;
        this.now = now;
        this.numbers = numbers;
        this.ready = status.equals("READY");
        this.status = status;
        this.generalDays = generalDays;
        this.adverseDays = adverseDays;
    }

    List<Conflict> conflicts() {
        return conflicts;
    }

    boolean immediate() {
        return immediate;
    }

    private record Entry(LocalVersion value, @Nullable LocalVersion original, boolean direct) {}

    List<Step> calculate(LocalVersion current, List<LocalVersion> planned) {
        if (command.followUps().values().stream().anyMatch(f -> f.at() != null)) {
            // 시간을 바꿔서 원래 영향이 없던 예약을 후속 검토 대상으로 만들 수 없다.
            var original = new OperatingSchedule(command, now, numbers, status, generalDays, adverseDays);
            original.evaluate(current, planned, Map.of());
            for (var follow : command.followUps().entrySet()) {
                if (follow.getValue().at() != null && !original.confirmations.contains(follow.getKey()))
                    conflicts.add(new Conflict("FOLLOW_UP_UNCONFIRMED", follow.getKey()));
            }
        }
        return evaluate(current, planned, command.followUps());
    }

    private List<Step> evaluate(
            LocalVersion current, List<LocalVersion> planned, Map<String, OperatingChange.FollowUp> adjustments) {
        var oldBase = new HashMap<String, LocalVersion>();
        var timeline = new ArrayList<Entry>();
        LocalVersion previous = current;
        LocalVersion target = null;
        for (var stored : planned) {
            // 개별 필드가 없던 예약은 취소·이동 전의 직전 버전과 비교한다.
            var fields = stored.directChangeFields().isEmpty()
                    ? changedFields(previous, stored, stored.directChangeItems())
                    : stored.directChangeFields();
            var productFields = stored.productFields();
            if (productFields.isEmpty() && stored.directChangeItems().contains("PRODUCTS"))
                productFields = ProductChanges.fields(previous.products(), stored.products());
            var row = stored.withFields(fields, productFields);
            String id = Objects.requireNonNull(row.reservationId());
            oldBase.put(id, previous);
            previous = row;
            if (id.equals(command.target())) target = row;
            else timeline.add(new Entry(adjust(row, adjustments.get(id)), row, false));
        }
        if (command.target() != null && target == null) {
            conflicts.add(new Conflict("RESERVATION_INVALID", command.target()));
            return List.of();
        }
        boolean cancel = command.action().equals("CANCEL")
                || (command.items().isEmpty()
                        && target != null
                        && !target.directChangeItems().contains("PRODUCTS")
                        && !keepExistingMonths(target));
        if (cancel) {
            steps.add(new Step(Objects.requireNonNull(target), target, "CANCELLED", false, null, List.of()));
        } else {
            immediate = ready;
            if (command.productChange()) {
                var submitted = Objects.requireNonNull(command.products());
                // 예약 시점에 이미 적용될 상품과 비교한다. 중간에 오른 가격을 현재 가격으로 되돌리는 것도 예약이다.
                var at = Objects.requireNonNullElse(command.effectiveAt(), now);
                var before = current;
                for (var version : planned) {
                    if (!version.effectiveAt().isBefore(at)) break;
                    before = version;
                }
                immediate =
                        target == null && (ready || ProductChanges.additionsAndStopsOnly(before.products(), submitted));
                if (ProductChanges.duplicate(submitted))
                    conflicts.add(new Conflict("PRODUCT_CODE_DUPLICATE", command.target()));
            }
            if (immediate != (command.effectiveAt() == null) || (ready && target != null)) {
                conflicts.add(new Conflict("EFFECTIVE_AT_OUT_OF_RANGE", command.target()));
            }
            var proposed = command.productChange() ? productVersion(current, target) : direct(target);
            timeline.add(new Entry(proposed, target, true));
        }
        // 같은 시각의 기존 예약은 새 변경 뒤에 두고, 이동 전에 어떤 영향이 있는지 판정한다.
        timeline.sort(Comparator.comparing((Entry entry) -> entry.value().effectiveAt())
                .thenComparing(Entry::direct, Comparator.reverseOrder()));
        previous = current;
        checkProducts(current, current.reservationId());
        for (var entry : timeline) {
            var row = entry.value();
            if (entry.direct() && !command.productChange())
                row = row.withFields(changedFields(previous, row, command.items()), row.productFields());
            // 신규 예약의 검토 결과에는 저장 전 임시 번호를 노출하지 않는다.
            var conflictId = entry.direct() ? command.target() : row.reservationId();
            if (!previous.equals(current) && previous.effectiveAt().isEqual(row.effectiveAt())) {
                conflicts.add(new Conflict("SAME_TIME_DUPLICATE", conflictId));
            }
            ProductChanges products = new ProductChanges(previous.products(), false, false);
            if (entry.direct() && command.productChange()) {
                row = withProductFields(previous, row, target);
                if (!ProductChanges.validSubmission(previous.products(), row.products())
                        || (target == null && row.productFields().isEmpty())) {
                    conflicts.add(new Conflict("PRODUCT_CHANGE_CONFLICT", conflictId));
                }
                products = new ProductChanges(row.products(), false, false);
            } else if (row.directChangeItems().contains("PRODUCTS")) {
                var original = Objects.requireNonNull(oldBase.get(row.reservationId()));
                products = ProductChanges.apply(original.products(), row, previous.products());
                if (products.conflict()) conflicts.add(new Conflict("PRODUCT_CHANGE_CONFLICT", conflictId));
            }
            LocalVersion updated = inherit(previous, row, products);
            if (entry.direct()) {
                if (!command.productChange() && !matchesSubmission(updated.rule()))
                    conflicts.add(new Conflict("RULE_MISMATCH", conflictId));
                boolean replace = entry.original() != null;
                var changed = differences(previous, updated);
                if (replace
                        && (command.productChange()
                                ? updated.directChangeItems().isEmpty()
                                : changed.isEmpty())
                        && command.action().equals("REPLACE")) {
                    var old = Objects.requireNonNull(entry.original());
                    steps.add(new Step(old, old, "CANCELLED", false, null, List.of()));
                    continue;
                }
                var original = entry.original();
                if (original != null && unchanged(original, updated)) {
                    steps.add(new Step(original, original, "KEPT", false, null, changed));
                    checkProducts(original, conflictId);
                    previous = original;
                    continue;
                }
                var earliest = immediate ? null : validateTime(updated, conflictId);
                steps.add(new Step(
                        updated,
                        immediate && command.productChange() ? current : entry.original(),
                        replace ? "REPLACED" : "REGISTERED",
                        false,
                        replace ? earliest : null,
                        changed));
            } else {
                var old = Objects.requireNonNull(entry.original());
                String id = Objects.requireNonNull(old.reservationId());
                updated = followUp(
                        previous, updated, old, Objects.requireNonNull(oldBase.get(id)), products.noticeChanged());
            }
            if (entry.direct() || !updated.equals(entry.original())) checkFare(updated, conflictId);
            checkProducts(updated, conflictId);
            previous = updated;
        }
        for (var id : command.followUps().keySet()) {
            if (!confirmations.contains(id)) conflicts.add(new Conflict("FOLLOW_UP_UNCONFIRMED", id));
        }
        steps.sort(Comparator.comparing(s -> s.value().effectiveAt()));
        return List.copyOf(steps);
    }

    private boolean keepExistingMonths(LocalVersion target) {
        return command.action().equals("REPLACE")
                && !command.rule().has(FIELD)
                && !target.directChangeMonths().isEmpty();
    }

    private static boolean unchanged(LocalVersion old, LocalVersion updated) {
        return old.effectiveAt().isEqual(updated.effectiveAt())
                && old.changeKind().equals(updated.changeKind())
                && old.body().equals(updated.body())
                && old.summary().equals(updated.summary())
                && old.rule().equals(updated.rule())
                && old.products().equals(updated.products())
                && old.productFields().equals(updated.productFields())
                && Set.copyOf(old.directChangeFields()).equals(Set.copyOf(updated.directChangeFields()))
                && old.directChangeMonths().equals(updated.directChangeMonths())
                && Set.copyOf(old.directChangeItems()).equals(Set.copyOf(updated.directChangeItems()));
    }

    private LocalVersion productVersion(LocalVersion current, @Nullable LocalVersion target) {
        var submitted = Objects.requireNonNull(command.products());
        if (target != null
                && command.action().equals("ADD")
                && (!target.effectiveAt().isEqual(Objects.requireNonNullElse(command.effectiveAt(), now))
                        || !ProductChanges.preserves(target, submitted)))
            conflicts.add(new Conflict("RESERVATION_INVALID", target.reservationId()));
        var source = target == null ? current : target;
        return new LocalVersion(
                numbers.next(),
                target != null ? target.reservationId() : immediate ? null : numbers.next(),
                immediate ? now : Objects.requireNonNullElse(command.effectiveAt(), now),
                command.kind(),
                command.body().isEmpty() ? source.body() : command.body(),
                command.summary().isEmpty() ? source.summary() : command.summary(),
                target == null ? List.of() : target.directChangeItems(),
                target == null ? List.of() : target.directChangeMonths(),
                target == null ? List.of() : target.directChangeFields(),
                source.rule().objectNode(),
                source.rule(),
                submitted);
    }

    private LocalVersion withProductFields(LocalVersion before, LocalVersion row, @Nullable LocalVersion target) {
        var fields = ProductChanges.fields(before.products(), row.products());
        if (target != null && command.action().equals("ADD")) {
            for (var code : target.productFields().propertyNames()) {
                var names = fields.withArrayProperty(code);
                for (var key : target.productFields().path(code)) {
                    if (!names.valueStream().anyMatch(key::equals)) names.add(key);
                }
            }
        }
        var items = new LinkedHashSet<>(row.directChangeItems());
        if (fields.isEmpty()) items.remove("PRODUCTS");
        else items.add("PRODUCTS");
        return new LocalVersion(
                row.versionId(),
                row.reservationId(),
                row.effectiveAt(),
                row.changeKind(),
                row.body(),
                row.summary(),
                List.copyOf(items),
                row.directChangeMonths(),
                row.directChangeFields(),
                fields,
                row.rule(),
                row.products());
    }

    private LocalVersion direct(@Nullable LocalVersion target) {
        var items = new LinkedHashSet<>(command.items());
        var months = new TreeSet<>(command.months());
        var rule = command.rule().deepCopy();
        var products = rule.arrayNode();
        if (target != null) {
            if (target.directChangeItems().contains("PRODUCTS")) {
                items.add("PRODUCTS");
                products = target.products();
            }
            if (keepExistingMonths(target)) {
                // 구형 요청에서 시간표를 생략해도 이 예약의 직접 변경 월은 유지한다.
                items.add(ITEM);
                months.addAll(target.directChangeMonths());
                rule.set(FIELD, target.rule().path(FIELD));
            }
            if (command.action().equals("ADD")) {
                // 추가는 기존 예약에서 직접 지정한 값도 보존한다. 같은 달을 고치는 작업은 교체다.
                if (!target.effectiveAt().isEqual(Objects.requireNonNullElse(command.effectiveAt(), now))
                        || !Collections.disjoint(target.directChangeMonths(), months)
                        || target.directChangeFields().stream()
                                .anyMatch(key -> command.items().stream()
                                                .anyMatch(group -> GROUPS.getOrDefault(group, List.of())
                                                        .contains(key))
                                        && !target.rule().path(key).equals(rule.path(key)))) {
                    conflicts.add(new Conflict("RESERVATION_INVALID", target.reservationId()));
                }
                items.addAll(target.directChangeItems());
                months.addAll(target.directChangeMonths());
                copyFields(target.rule(), rule, target.directChangeFields());
                rule.set(
                        FIELD,
                        MonthlyOperatingHours.apply(
                                rule.has(FIELD) ? rule.path(FIELD) : rule.arrayNode(),
                                target.rule().path(FIELD),
                                target.directChangeMonths()));
            }
        }
        String id = target != null ? target.reservationId() : (ready ? null : numbers.next());
        return new LocalVersion(
                numbers.next(),
                id,
                Objects.requireNonNullElse(command.effectiveAt(), now),
                command.kind(),
                command.body(),
                command.summary(),
                List.copyOf(items),
                List.copyOf(months),
                target != null && command.action().equals("ADD") ? target.directChangeFields() : List.of(),
                target == null ? rule.objectNode() : target.productFields(),
                rule,
                products);
    }

    private static LocalVersion adjust(LocalVersion row, OperatingChange.@Nullable FollowUp follow) {
        if (follow == null) return row;
        return new LocalVersion(
                row.versionId(),
                row.reservationId(),
                Objects.requireNonNullElse(follow.at(), row.effectiveAt()),
                Objects.requireNonNullElse(follow.kind(), row.changeKind()),
                Objects.requireNonNullElse(follow.body(), row.body()),
                Objects.requireNonNullElse(follow.summary(), row.summary()),
                row.directChangeItems(),
                row.directChangeMonths(),
                row.directChangeFields(),
                row.productFields(),
                row.rule(),
                row.products());
    }

    private static List<String> changedFields(LocalVersion before, LocalVersion row, List<String> items) {
        // ADD는 기존 직접 지정을 유지하고 이번 요청에 명시한 항목에서만 새 변경을 찾는다.
        var result = new LinkedHashSet<>(row.directChangeFields());
        for (var group : items) {
            var keys = GROUPS.getOrDefault(group, List.of());
            for (var key : keys) {
                if (keys.size() == 1
                        || !before.rule().path(key).equals(row.rule().path(key))) result.add(key);
            }
        }
        return List.copyOf(result);
    }

    private static void copyFields(ObjectNode source, ObjectNode result, List<String> fields) {
        for (var key : fields) result.set(key, source.path(key));
    }

    private static LocalVersion inherit(LocalVersion before, LocalVersion row, ProductChanges products) {
        var rule = before.rule().deepCopy();
        copyFields(row.rule(), rule, row.directChangeFields());
        if (!row.directChangeMonths().isEmpty()) {
            rule.set(
                    FIELD,
                    MonthlyOperatingHours.apply(
                            before.rule().path(FIELD), row.rule().path(FIELD), row.directChangeMonths()));
        }
        return new LocalVersion(
                row.versionId(),
                row.reservationId(),
                row.effectiveAt(),
                row.changeKind(),
                row.body(),
                row.summary(),
                row.directChangeItems(),
                row.directChangeMonths(),
                row.directChangeFields(),
                row.productFields(),
                rule,
                products.products());
    }

    private boolean matchesSubmission(ObjectNode actual) {
        var expected = command.rule().deepCopy();
        if (!expected.has(FIELD)) expected.set(FIELD, actual.path(FIELD));
        return expected.equals(actual);
    }

    private LocalVersion followUp(
            LocalVersion before,
            LocalVersion updated,
            LocalVersion old,
            LocalVersion oldBase,
            boolean productNoticeChanged) {
        String id = Objects.requireNonNull(old.reservationId());
        boolean changedNotice = productNoticeChanged
                || previousValuesDiffer(
                        oldBase.rule().path(FIELD), before.rule().path(FIELD), old.directChangeMonths())
                || old.directChangeFields().stream()
                        .anyMatch(key ->
                                !oldBase.rule().path(key).equals(before.rule().path(key)));
        boolean changedValues =
                !old.rule().equals(updated.rule()) || !old.products().equals(updated.products());
        if (!changedValues && !changedNotice) return old;
        // 원문과 요약에는 이어받은 조건도 적혀 있을 수 있다. 자유 서술의 정합성은 관리자가 대조한다.
        confirmations.add(id);
        if (!command.followUps().containsKey(id)) conflicts.add(new Conflict("FOLLOW_UP_UNCONFIRMED", id));
        changedNotice |= !old.body().equals(updated.body()) || !old.summary().equals(updated.summary());
        if (!changedNotice
                && (!old.effectiveAt().isEqual(updated.effectiveAt())
                        || !old.changeKind().equals(updated.changeKind()))) {
            conflicts.add(new Conflict("FOLLOW_UP_UNCONFIRMED", id));
        }
        if (changedNotice) {
            updated = new LocalVersion(
                    numbers.next(),
                    id,
                    updated.effectiveAt(),
                    updated.changeKind(),
                    updated.body(),
                    updated.summary(),
                    updated.directChangeItems(),
                    updated.directChangeMonths(),
                    updated.directChangeFields(),
                    updated.productFields(),
                    updated.rule(),
                    updated.products());
        }
        steps.add(new Step(
                updated,
                old,
                changedNotice ? "REPLACED" : "RECALCULATED",
                true,
                changedNotice ? validateTime(updated, id) : null,
                differences(before, updated)));
        return updated;
    }

    private OffsetDateTime validateTime(LocalVersion row, @Nullable String id) {
        var earliest = now.plusDays(row.changeKind().equals("ADVERSE") ? adverseDays : generalDays);
        if (row.effectiveAt().isBefore(earliest)) conflicts.add(new Conflict("NOTICE_PERIOD_SHORT", id));
        if (row.effectiveAt().isAfter(now.plusDays(90)) || !row.effectiveAt().isAfter(now))
            conflicts.add(new Conflict("EFFECTIVE_AT_OUT_OF_RANGE", id));
        return earliest;
    }

    // Rent R-RNT-10. 도난 전환까지의 요금이 rental_fee.amount의 integer 범위 안인지 확인한다.
    private void checkFare(LocalVersion row, @Nullable String id) {
        var rule = row.rule();
        int present = 0;
        for (var field : OperatingChange.FARE_FIELDS) if (!rule.path(field).isNull()) present++;
        if (present != 0 && present != OperatingChange.FARE_FIELDS.size()) {
            conflicts.add(new Conflict("RULE_MISMATCH", id));
            return;
        }
        if (present > 0 && !fareFits(rule)) conflicts.add(new Conflict("FEE_OUT_OF_RANGE", id));
    }

    static boolean fareFits(ObjectNode rule) {
        if (!rule.path("feeCap").isNull()) return true;
        long minutes = rule.path("theftHours").asLong() * 60L;
        int fee = rule.path("unitFee").asInt();
        if (fee == 0 || minutes <= rule.path("graceMinutes").asLong()) return true;
        long units = Math.ceilDiv(minutes, rule.path("chargeUnitMinutes").asLong());
        // 두 입력이 모두 최댓값이면 곱 자체가 long 범위를 넘을 수 있다.
        return units <= Integer.MAX_VALUE / fee;
    }

    private void checkProducts(LocalVersion row, @Nullable String id) {
        int selling = 0;
        for (var product : row.products())
            if (product.path("saleStatus").asString().equals("SELLING")) selling++;
        if ((selling > 0 && row.rule().path("refundDays").isNull())
                || row.rule().path("refundDays").isNull()
                        != row.rule().path("refundType").isNull())
            conflicts.add(new Conflict("REFUND_RULE_MISSING", id));
        if (status.equals("ACTIVE") && (selling < 1 || selling > 20))
            conflicts.add(new Conflict("PRODUCT_COUNT_OUT_OF_RANGE", id));
    }

    private static boolean differs(LocalVersion a, LocalVersion b, String group) {
        return GROUPS.getOrDefault(group, List.of()).stream()
                .anyMatch(k -> !a.rule().path(k).equals(b.rule().path(k)));
    }

    private static List<String> differences(LocalVersion a, LocalVersion b) {
        var changed = new ArrayList<String>();
        if (!a.body().equals(b.body())) changed.add("BODY");
        for (var code : List.of("FARE", "FEE_CAP", "THEFT_HOURS", "LOSS_HOURS", "REFUND"))
            if (differs(a, b, code)) changed.add(code);
        if (!a.rule().path(FIELD).equals(b.rule().path(FIELD))) changed.add(ITEM);
        if (!a.products().equals(b.products())) changed.add("PRODUCTS");
        return changed;
    }
}
