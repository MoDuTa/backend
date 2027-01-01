package com.moduta.integration.application;

import java.math.BigDecimal;
import java.nio.*;
import java.nio.charset.*;
import java.util.*;

/** F-ITG-03. 승인된 열만 저장하고 오류에는 원문을 포함하지 않는다. */
public final class AssetCsv {
    private AssetCsv() {}

    public static final List<String> STATION = List.of(
            "sourceStationId",
            "stationName",
            "address",
            "latitude",
            "longitude",
            "districtCode",
            "adminDongCode",
            "rackCount");

    public record Row(int line, String key, Map<String, String> values) {}

    public record Problem(int line, String column, String reason) {}

    public record Report(List<Row> rows, List<Problem> problems) {}

    public static Report validate(byte[] input, String kind, String region, Set<String> areas, int expected) {
        return validate(input, kind, region, areas, expected, false);
    }

    static Report validate(
            byte[] input, String kind, String region, Set<String> areas, int expected, boolean correction) {
        List<Problem> errors = new ArrayList<>();
        List<Row> result = new ArrayList<>();
        List<List<String>> records;
        try {
            String csv = StandardCharsets.UTF_8
                    .newDecoder()
                    .decode(ByteBuffer.wrap(input))
                    .toString();
            records = parse(csv.startsWith("\uFEFF") ? csv.substring(1) : csv);
        } catch (CharacterCodingException | IllegalArgumentException e) {
            return failure("FORMAT");
        }
        List<String> required = switch (kind) {
            case "BIKE" -> List.of("sourceBikeId", "bikeType", "devicePublicKey");
            case "BEACON" -> List.of("beaconId");
            case "MAPPING" -> List.of("beaconId", "stationId", "action");
            case "STATION" -> STATION;
            default -> throw new IllegalArgumentException("자료 종류");
        };
        if (records.isEmpty()) return failure("HEADER");
        var header = records.getFirst();
        if (!header.containsAll(required))
            return new Report(
                    List.of(),
                    required.stream()
                            .filter(h -> !header.contains(h))
                            .map(h -> new Problem(1, h, "HEADER"))
                            .toList());
        if (header.isEmpty()
                || new HashSet<>(header).size() != header.size()
                || header.stream()
                        .anyMatch(
                                h -> h.isBlank()
                                        || h.toLowerCase(Locale.ROOT)
                                                .replaceAll("[^a-z가-힣]", "")
                                                .matches(
                                                        ".*(privatekey|secret|password|phone|email|birth|member|username|realname|개인키|전화|이메일|성명|생년|회원|주민).*")))
            return failure("HEADER");
        if (records.size() - 1 != expected
                || expected < 0
                || (expected == 0 && !(correction && Set.of("STATION", "BIKE").contains(kind))))
            return failure("COUNT");
        Set<String> ids = new HashSet<>(), keys = new HashSet<>();
        for (int i = 1; i < records.size(); i++) {
            int line = i + 1;
            var cells = records.get(i);
            if (cells.size() != header.size()) {
                errors.add(new Problem(line, "*", "WIDTH"));
                continue;
            }
            Map<String, String> data = new LinkedHashMap<>();
            for (String h : required) {
                String value = cells.get(header.indexOf(h)).strip();
                data.put(h, value);
                if (value.isBlank()) errors.add(new Problem(line, h, "MISSING"));
            }
            String id = data.getOrDefault(required.getFirst(), "");
            if (id.getBytes(StandardCharsets.UTF_8).length > 2048 || !ids.add(id))
                errors.add(new Problem(line, required.getFirst(), "LENGTH_OR_DUPLICATE"));
            switch (kind) {
                case "STATION" -> {
                    for (String h : List.of("operatingHours", "closedDays"))
                        if (header.contains(h))
                            data.put(h, cells.get(header.indexOf(h)).strip());
                    for (String h : List.of("latitude", "longitude", "rackCount")) {
                        try {
                            String v = data.getOrDefault(h, "");
                            if (h.equals("rackCount")
                                    ? (!v.matches("[0-9]+") || Integer.parseInt(v) < 1)
                                    : (!v.matches("-?[0-9]+(\\.[0-9]+)?")
                                            || new BigDecimal(v)
                                                            .abs()
                                                            .compareTo(
                                                                    BigDecimal.valueOf(h.equals("latitude") ? 90 : 180))
                                                    > 0)) throw new NumberFormatException();
                        } catch (NumberFormatException e) {
                            errors.add(new Problem(line, h, "RANGE"));
                        }
                    }
                    String area = data.getOrDefault("districtCode", "") + ":" + data.getOrDefault("adminDongCode", "");
                    if (!area.matches("[0-9]{5}:[0-9]{10}") || !areas.contains(region + ":" + area))
                        errors.add(new Problem(line, "adminDongCode", "AREA"));
                }
                case "BIKE" -> {
                    switch (data.getOrDefault("bikeType", "")) {
                        case "일반", "일반형" -> data.put("bikeType", "일반형");
                        case "전기", "전기형" -> data.put("bikeType", "전기형");
                        default -> errors.add(new Problem(line, "bikeType", "TYPE"));
                    }
                    String key = data.getOrDefault("devicePublicKey", "");
                    try {
                        byte[] raw = Base64.getDecoder().decode(key);
                        if (raw.length != 32
                                || !Base64.getEncoder().encodeToString(raw).equals(key)
                                || !keys.add(key)) throw new IllegalArgumentException();
                    } catch (IllegalArgumentException e) {
                        errors.add(new Problem(line, "devicePublicKey", "KEY"));
                    }
                }
                default -> {
                    if (!id.matches("(?!000)[0-9]{3}" + "-(?U)\\S{1,36}"))
                        errors.add(new Problem(line, "beaconId", "REGION"));
                    if (kind.equals("MAPPING")) {
                        if (!data.getOrDefault("stationId", "")
                                .matches("(?!000)[0-9]{3}"
                                        + "-[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}"))
                            errors.add(new Problem(line, "stationId", "STATION"));
                        if (!Set.of("설치", "철거").contains(data.getOrDefault("action", "")))
                            errors.add(new Problem(line, "action", "ACTION"));
                    }
                }
            }
            result.add(new Row(line, id, Map.copyOf(data)));
        }
        return new Report(errors.isEmpty() ? List.copyOf(result) : List.of(), List.copyOf(errors));
    }

    private static Report failure(String reason) {
        return new Report(List.of(), List.of(new Problem(1, "*", reason)));
    }

    private static List<List<String>> parse(String csv) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false, closed = false;
        for (int i = 0; i < csv.length(); i++) {
            char c = csv.charAt(i);
            if (c == 0) throw new IllegalArgumentException();
            if (quoted) {
                if (c != '"') field.append(c);
                else if (i + 1 < csv.length() && csv.charAt(i + 1) == '"') {
                    field.append('"');
                    i++;
                } else {
                    quoted = false;
                    closed = true;
                }
            } else if (c == ',' || c == '\n' || c == '\r') {
                row.add(field.toString());
                field.setLength(0);
                closed = false;
                if (c != ',') {
                    rows.add(row);
                    row = new ArrayList<>();
                    if (c == '\r' && i + 1 < csv.length() && csv.charAt(i + 1) == '\n') i++;
                }
            } else if (closed) throw new IllegalArgumentException();
            else if (c == '"') {
                if (!field.isEmpty()) throw new IllegalArgumentException();
                quoted = true;
            } else field.append(c);
        }
        if (quoted) throw new IllegalArgumentException();
        if (closed || !field.isEmpty() || !row.isEmpty()) {
            row.add(field.toString());
            rows.add(row);
        }
        return rows;
    }
}
