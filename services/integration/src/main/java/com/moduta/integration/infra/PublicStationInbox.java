package com.moduta.integration.infra;

import com.moduta.integration.application.*;
import com.moduta.integration.application.ReceiveAssets.FileEntry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** F-ITG-06·13·15 승인된 공개 자료를 재검사한다. 판별 자료는 마지막에 게시한다. */
@Component
@ConditionalOnProperty("moduta.assets.public-root")
@Slf4j
public class PublicStationInbox {
    public record Notice(
            ConvertStations.Source source, List<PublicStations.Input> rows, ReceiveAssets.Manifest dataset) {}

    private final Path root;
    private final Set<String> areas;
    private final ConvertStations convert;
    private final ReceiveAssets receive;
    private final AssetPermission permission;
    private final JsonMapper json;
    private final JdbcClient db;

    public PublicStationInbox(
            @Value("${moduta.assets.public-root}") String root,
            @Value("${moduta.assets.approved-areas:}") String areas,
            ConvertStations convert,
            ReceiveAssets receive,
            AssetPermission permission,
            JsonMapper json,
            JdbcClient db) {
        this.root = Path.of(root).toAbsolutePath().normalize();
        this.areas = areas.isBlank() ? Set.of() : Set.copyOf(Arrays.asList(areas.split(",")));
        this.convert = convert;
        this.receive = receive;
        this.permission = permission;
        this.json = json;
        this.db = db;
    }

    private static final Pattern PRIVATE =
            Pattern.compile("(?i)@|01[016789][ .-]?[0-9]{3,4}[ .-]?[0-9]{4}|[0-9]{6}-[1-8][0-9]{6}");
    private static final Set<String> RAW = Set.of(
            "lcgvmnInstCd",
            "rntstnId",
            "rntstnNm",
            "lotnoAddr",
            "lat",
            "lot",
            "stationId",
            "stationName",
            "address",
            "stationLatitude",
            "stationLongitude",
            "번호",
            "대여소명",
            "주소",
            "id",
            "name",
            "x_pos",
            "y_pos");

    @Scheduled(fixedDelayString = "${moduta.assets.public-poll-ms:300000}")
    public void poll() throws IOException {
        Path scope = root.resolve(permission.region()).resolve("assets/dataset");
        if (!Files.isDirectory(scope, LinkOption.NOFOLLOW_LINKS)
                || !scope.toRealPath().startsWith(root.toRealPath())) return;
        try (var files = Files.find(scope, 4, (p, a) -> a.isRegularFile() && p.endsWith("public.json"))) {
            Map<List<String>, Map.Entry<Path, Notice>> latest = new HashMap<>();
            Set<List<String>> ambiguous = new HashSet<>();
            for (Path file : files.toList()) {
                try {
                    if (Files.size(file) > 10000000) throw new IOException();
                    var notice = json.readValue(Files.readAllBytes(file), Notice.class);
                    var m = notice.dataset();
                    var key = List.of(m.legacyOrgId(), m.sourceSystemId());
                    var current = latest.get(key);
                    var at = Objects.requireNonNull(notice.source().observed()).toInstant();
                    if (current == null
                            || at.isAfter(current.getValue().source().observed().toInstant())) {
                        latest.put(key, Map.entry(file, notice));
                        ambiguous.remove(key);
                    } else if (at.equals(current.getValue().source().observed().toInstant())) ambiguous.add(key);
                } catch (IOException | RuntimeException ex) {
                    warn(file, "목록 오류");
                    return;
                }
            }
            latest.forEach((key, item) -> {
                if (ambiguous.contains(key)) {
                    warn(item.getKey(), "기준 시각 중복");
                    return;
                }
                try {
                    accept(item.getKey(), item.getValue());
                } catch (IOException | RuntimeException ex) {
                    warn(item.getKey(), "자료 검증 또는 접수 실패");
                }
            });
        }
    }

    private void warn(Path file, String reason) {
        String bundle =
                file.getNameCount() > 1 ? file.getName(file.getNameCount() - 2).toString() : "";
        log.warn(
                "공개 자료 확인 보류 묶음={} 사유={}",
                bundle.matches("[A-Za-z0-9_-]{1,40}")
                                && !PRIVATE.matcher(bundle).find()
                        ? bundle
                        : "형식 오류",
                reason);
    }

    private void accept(Path file, Notice notice) throws IOException {
        var m = notice.dataset();
        var src = notice.source();
        String region = permission.region();
        String prefix = region + "/assets/dataset/" + m.legacyOrgId();
        if (!region.equals(m.tenantId())
                || !"DATASET".equals(m.kind())
                || !m.files().isEmpty()
                || !src.bundle().equals(m.bundleId())
                || !src.version().equals(m.sourceVersion())
                || !root.resolve(prefix)
                        .resolve(m.sourceVersion())
                        .resolve(m.bundleId())
                        .equals(file.getParent())
                || !m.legacyOrgId().matches("[A-Za-z0-9_-]{1,40}")
                || !m.bundleId().matches("[A-Za-z0-9_-]{1,40}")
                || !m.sourceVersion().matches("[A-Za-z0-9_-]{1,40}")) throw new IOException();
        if (!db.sql(
                        "select exists(select from source_config where config_id=? and legacy_org_id=? and source_system_id=? and data_kind='PUBLIC' and location_ref=?)")
                .params(src.config(), m.legacyOrgId(), m.sourceSystemId(), prefix)
                .query(Boolean.class)
                .single()) throw new IOException();
        for (String ref : List.of(src.reference(), src.regionRef()))
            if (!ref.matches("[A-Za-z0-9_-]{1,120}") || PRIVATE.matcher(ref).find()) throw new IOException();
        for (var row : notice.rows()) {
            if (!RAW.containsAll(row.original().keySet())
                    || !allowed().containsAll(row.confirmed().keySet())) throw new IOException();
            for (var fields : List.of(row.original(), row.confirmed()))
                for (var entry : fields.entrySet()) {
                    if (Set.of(
                                            "latitude",
                                            "longitude",
                                            "lat",
                                            "lot",
                                            "stationLatitude",
                                            "stationLongitude",
                                            "x_pos",
                                            "y_pos")
                                    .contains(entry.getKey())
                            && entry.getValue().matches("-?[0-9]+[.][0-9]+")) continue;
                    if (PRIVATE.matcher(entry.getValue()).find()) throw new IOException();
                }
        }
        if (db.sql(
                        "select exists(select from asset_submission where legacy_org_id=? and kind='DATASET' and bundle_id=? and source_version=?)")
                .params(m.legacyOrgId(), m.bundleId(), m.sourceVersion())
                .query(Boolean.class)
                .single()) return;
        if (areas.isEmpty()) {
            warn(file, "행정구역 미설정");
            return;
        }
        if (permission.refresh() < 0 || receive.pendingDataset(m)) {
            warn(file, "등록 조건 미충족");
            return;
        }
        var result = convert.execute(src, notice.rows(), areas);
        if (result.status().equals("INCOMPLETE")) {
            warn(file, "보완 필요");
            return;
        }
        int stations = (int) result.output().decisions().stream()
                .filter(d -> d.state().equals("READY"))
                .count();
        Path bike = file.resolveSibling("bike.csv");
        if (!Files.isRegularFile(bike, LinkOption.NOFOLLOW_LINKS) || Files.size(bike) > 10000000) {
            warn(file, "자전거 파일 없음 또는 크기 초과");
            return;
        }
        byte[] bikes = Files.readAllBytes(bike);
        String bikeText = new String(bikes, StandardCharsets.UTF_8);
        int count = Math.toIntExact(bikeText.lines().count() - 1);
        if (PRIVATE.matcher(bikeText).find()
                || !(count == 0
                        ? emptyBikeHeader(bikeText)
                        : AssetCsv.validate(bikes, "BIKE", region, areas, count)
                                .problems()
                                .isEmpty())) {
            warn(file, "자전거 파일 오류");
            return;
        }
        if (count == 0 && stations == 0) return;
        String header = String.join(",", AssetCsv.STATION) + ",operatingHours,closedDays\r\n";
        byte[] csv = (stations == 0 ? header : result.output().csv()).getBytes(StandardCharsets.UTF_8);
        var manifest = new ReceiveAssets.Manifest(
                region,
                m.configId(),
                m.legacyOrgId(),
                m.sourceSystemId(),
                m.formatVersion(),
                m.mappingVersion(),
                m.kind(),
                m.sourceVersion(),
                m.bundleId(),
                m.expiresAt(),
                List.of(
                        new FileEntry("STATION", "station.csv", csv.length, stations, ReceiveAssets.digest(csv)),
                        new FileEntry("BIKE", "bike.csv", bikes.length, count, ReceiveAssets.digest(bikes))),
                m.previousId(),
                m.correctionRef());
        ReceiveAssets.validate(manifest, region);
        Path target = file.resolveSibling("station.csv");
        try {
            Path temporary = Files.createTempFile(file.getParent(), "station-", ".tmp");
            try {
                Files.write(temporary, csv);
                Files.move(temporary, target);
            } finally {
                Files.deleteIfExists(temporary);
            }
        } catch (FileAlreadyExistsException exists) {
            if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)
                    || Files.size(target) != csv.length
                    || !Arrays.equals(csv, Files.readAllBytes(target))) throw new IOException();
        }
        if (!receive.waiting(manifest)) receive.acceptPublic(manifest, prefix, result);
    }

    private static boolean emptyBikeHeader(String text) {
        var names =
                Arrays.asList(text.replaceFirst("^\uFEFF", "").stripTrailing().split(",", -1));
        return names.containsAll(List.of("sourceBikeId", "bikeType", "devicePublicKey"))
                && new HashSet<>(names).size() == names.size()
                && names.stream().noneMatch(String::isBlank);
    }

    private static Set<String> allowed() {
        var keys = new HashSet<>(AssetCsv.STATION);
        keys.add("operatingHours");
        keys.add("closedDays");
        return keys;
    }
}
