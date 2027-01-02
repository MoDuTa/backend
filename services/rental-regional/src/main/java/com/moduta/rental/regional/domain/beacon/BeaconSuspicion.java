package com.moduta.rental.regional.domain.beacon;

import com.moduta.rental.regional.domain.copy.OperatingStations;
import com.moduta.rental.regional.domain.lock.DenyReason;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * 비콘이 고장 난 것으로 의심되는 대여소(D-RNT-16).
 *
 * @param faultKind 이상 종류. 막힌 까닭과 같다
 * @param firstMet 점검 기준일에 처음으로 기준 건수를 채운 잠금
 * @param denials 그 대여소 근처에서 그 까닭으로 반납하지 못한 잠금. 1시간 안에 모였고, 판정한 순서이며 기준 건수 이상이다
 */
public record BeaconSuspicion(
        String stationId, DenyReason faultKind, BeaconDenial firstMet, List<BeaconDenial> denials) {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    /** 잠금을 모아 세는 기간(기능명세서 0.5) */
    private static final Duration GATHERED_WITHIN = Duration.ofHours(1);

    /** 이상 종류마다 의심하는 건수(기능명세서 0.5) */
    private static final Map<DenyReason, Integer> THRESHOLDS =
            Map.of(DenyReason.NO_BEACON, 3, DenyReason.BEACON_UNKNOWN, 2);

    /** 기준 건수를 먼저 채운 것부터 */
    private static final Comparator<BeaconSuspicion> MET_ORDER = Comparator.comparing(
                    (BeaconSuspicion suspicion) -> suspicion.firstMet().judgedAt())
            .thenComparingLong(suspicion -> suspicion.firstMet().judgementId());

    /**
     * 1시간 안에 기준 건수를 채운 대여소와 이상 종류.
     *
     * @param denials 1시간보다 길게 읽은 잠금. 판정한 순서다
     * @return 대여소마다 기준을 먼저 채운 것부터. 날짜마다 나눈다(D-RNT-250)
     */
    public static Map<String, List<BeaconSuspicion>> findByStation(
            List<BeaconDenial> denials, OperatingStations stations) {
        Map<String, Map<DenyReason, List<BeaconDenial>>> grouped = new TreeMap<>();
        for (BeaconDenial denial : denials) {
            stations.findNearest(denial.center())
                    .ifPresent(stationId -> grouped.computeIfAbsent(stationId, id -> new EnumMap<>(DenyReason.class))
                            .computeIfAbsent(denial.reason(), reason -> new ArrayList<>())
                            .add(denial));
        }
        Map<String, List<BeaconSuspicion>> found = new TreeMap<>();
        grouped.forEach((stationId, byReason) -> {
            List<BeaconSuspicion> suspicions = byReason.entrySet().stream()
                    .flatMap(entry -> findByDate(stationId, entry.getKey(), entry.getValue()).stream())
                    .sorted(MET_ORDER)
                    .toList();
            if (!suspicions.isEmpty()) {
                found.put(stationId, suspicions);
            }
        });
        return found;
    }

    /** 잠금마다 그 잠금까지의 1시간에 모인 건수를 세어, 기준을 채운 날짜마다 하나씩 만든다. */
    private static Collection<BeaconSuspicion> findByDate(
            String stationId, DenyReason reason, List<BeaconDenial> denials) {
        Map<LocalDate, BeaconSuspicion> found = new TreeMap<>();
        int first = 0;
        for (int last = 0; last < denials.size(); last++) {
            BeaconDenial latest = denials.get(last);
            while (!isGathered(denials.get(first), latest)) {
                first++;
            }
            List<BeaconDenial> gathered = denials.subList(first, last + 1);
            if (gathered.size() >= Objects.requireNonNull(THRESHOLDS.get(reason))) {
                BeaconSuspicion suspicion = new BeaconSuspicion(stationId, reason, latest, gathered);
                found.merge(suspicion.checkDate(), suspicion, BeaconSuspicion::extendedTo);
            }
        }
        return found.values();
    }

    private static boolean isGathered(BeaconDenial earlier, BeaconDenial later) {
        return Duration.between(earlier.judgedAt(), later.judgedAt()).compareTo(GATHERED_WITHIN) < 0;
    }

    /** 먼저 충족된 때는 그대로 두고 근거만 가장 늦은 것으로 바꾼다. */
    private BeaconSuspicion extendedTo(BeaconSuspicion later) {
        return new BeaconSuspicion(stationId, faultKind, firstMet, later.denials());
    }

    /** 점검 기준일. 지금 날짜로 정하면 자정 직전에 보낸 건을 새 잠금이 없어도 다시 보낸다(D-RNT-250). */
    public LocalDate checkDate() {
        return lastJudgedAt().atZoneSameInstant(KOREA).toLocalDate();
    }

    public OffsetDateTime lastJudgedAt() {
        return denials.getLast().judgedAt();
    }

    /** 근거가 된 판정 번호. 이벤트에 글자로 담는다(EV-RNT-09). */
    public List<String> judgementIds() {
        return denials.stream()
                .map(denial -> String.valueOf(denial.judgementId()))
                .toList();
    }

    public List<String> bikeNos() {
        return denials.stream().map(BeaconDenial::bikeNo).distinct().toList();
    }
}
