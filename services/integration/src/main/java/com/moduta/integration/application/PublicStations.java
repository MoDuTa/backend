package com.moduta.integration.application;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Collectors;

/** F-ITG-13. 기관에서 확인한 보완값과 원본만 사용하고 재고 수치는 거치대 수로 쓰지 않는다. */
public final class PublicStations {
    private PublicStations() {}

    public record Input(
            String agency,
            String source,
            Map<String, String> original,
            Map<String, String> confirmed,
            boolean referenceOnly) {}

    public record Decision(
            int row, String state, List<String> issues, Map<String, String> original, Map<String, String> values) {
        public Decision(int row, String state, List<String> issues) {
            this(row, state, issues, Map.of(), Map.of());
        }
    }

    public record Output(List<Decision> decisions, String csv) {}

    public static Output convert(String region, List<Input> inputs, Set<String> areas, Map<String, String> registered) {
        var header = new ArrayList<>(AssetCsv.STATION);
        header.addAll(List.of("operatingHours", "closedDays"));
        List<Decision> decisions = new ArrayList<>();
        StringBuilder csv = new StringBuilder(String.join(",", header)).append("\r\n");
        Set<String> seen = new HashSet<>();
        int index = 0;
        for (var input : inputs) {
            index++;
            String agency = switch (region) {
                case "001" -> "1100000000";
                case "002" -> "3000000000";
                default -> throw new IllegalArgumentException("지역");
            };
            var raw = input.original;
            if (!agency.equals(input.agency) || !agency.equals(raw.getOrDefault("lcgvmnInstCd", agency))) {
                decisions.add(new Decision(index, "INCOMPLETE", List.of("agency")));
                continue;
            }
            if (input.referenceOnly) {
                decisions.add(new Decision(index, "REFERENCE", List.of()));
                continue;
            }
            List<String> fields = switch (input.source) {
                case "NATIONAL" -> List.of("rntstnId", "rntstnNm", "lotnoAddr", "lat", "lot");
                case "SEOUL" ->
                    region.equals("001")
                            ? List.of("stationId", "stationName", "address", "stationLatitude", "stationLongitude")
                            : List.of();
                case "DAEJEON" -> region.equals("002") ? List.of("번호", "대여소명", "주소") : List.of();
                case "DAEJEON_LIVE" ->
                    region.equals("002") ? List.of("id", "name", "address", "x_pos", "y_pos") : List.of();
                default -> List.of();
            };
            if (fields.isEmpty()) {
                decisions.add(new Decision(index, "INCOMPLETE", List.of("source")));
                continue;
            }
            Map<String, String> data = new HashMap<>();
            for (int i = 0; i < fields.size(); i++)
                data.put(header.get(i), raw.getOrDefault(fields.get(i), "").strip());
            String id = data.getOrDefault("sourceStationId", "");
            if (id.isBlank() || id.getBytes(StandardCharsets.UTF_8).length > 2048 || !seen.add(id)) {
                decisions.add(new Decision(index, "INCOMPLETE", List.of("sourceStationId")));
                continue;
            }
            var original = Map.copyOf(data);
            if ("".equals(registered.get(id))) {
                decisions.add(new Decision(index, "INCOMPLETE", List.of("sourceStationId"), original, Map.of()));
                continue;
            }
            if (registered.containsKey(id)) {
                decisions.add(new Decision(
                        index,
                        "REGISTERED",
                        List.of(registered.get(id)),
                        original,
                        Map.of("sourceStationId", registered.get(id))));
                continue;
            }
            var conflicts = new ArrayList<String>();
            input.confirmed.forEach((k, v) -> {
                if (!header.contains(k) || v.isBlank()) return;
                if (data.getOrDefault(k, "").isBlank()) data.put(k, v.strip());
                else if (!v.strip().equals(data.get(k))) conflicts.add(k);
            });
            if (!conflicts.isEmpty()) {
                decisions.add(new Decision(index, "INCOMPLETE", conflicts, original, data));
                continue;
            }
            String line = header.stream()
                            .map(k -> "\"" + data.getOrDefault(k, "").replace("\"", "\"\"") + "\"")
                            .collect(Collectors.joining(","))
                    + "\r\n";
            var check = AssetCsv.validate(
                    (String.join(",", header) + "\r\n" + line).getBytes(StandardCharsets.UTF_8),
                    "STATION",
                    region,
                    areas,
                    1);
            if (!check.problems().isEmpty()) {
                decisions.add(new Decision(
                        index,
                        "INCOMPLETE",
                        check.problems().stream()
                                .map(AssetCsv.Problem::column)
                                .distinct()
                                .toList(),
                        original,
                        data));
                continue;
            }
            decisions.add(new Decision(index, "READY", List.of(), original, data));
            csv.append(line);
        }
        boolean ok = decisions.stream().noneMatch(d -> d.state.equals("INCOMPLETE"))
                && decisions.stream().anyMatch(d -> d.state.equals("READY"));
        return new Output(List.copyOf(decisions), ok ? csv.toString() : "");
    }
}
