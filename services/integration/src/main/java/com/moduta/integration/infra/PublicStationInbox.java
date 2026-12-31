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
        this.areas = Set.copyOf(Arrays.asList(areas.split(",")));
        this.convert = convert;
        this.receive = receive;
        this.permission = permission;
        this.json = json;
        this.db = db;
    }

    private static final Pattern PRIVATE =
            Pattern.compile("(?i)@|01[016789][ .-]?[0-9]{3,4}[ .-]?[0-9]{4}|[0-9]{6}-[1-8][0-9]{6}|전화|연락처|성명|담당자");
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
            files.forEach(p -> {
                try {
                    accept(p);
                } catch (IOException | RuntimeException ex) {
                    log.warn("공개 자료 확인 보류");
                }
            });
        }
    }

    private void accept(Path file) throws IOException {
        if (Files.size(file) > 10000000) throw new IOException();
        Notice notice = json.readValue(Files.readAllBytes(file), Notice.class);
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
                for (String value : fields.values()) if (PRIVATE.matcher(value).find()) throw new IOException();
        }
        if (db.sql(
                        "select exists(select from asset_submission where legacy_org_id=? and kind='DATASET' and bundle_id=? and source_version=?)")
                .params(m.legacyOrgId(), m.bundleId(), m.sourceVersion())
                .query(Boolean.class)
                .single()) return;
        if (permission.refresh() < 0) return;
        var result = convert.execute(src, notice.rows(), areas);
        if (result.status().equals("INCOMPLETE")) return;
        int stations = (int) result.output().decisions().stream()
                .filter(d -> d.state().equals("READY"))
                .count();
        Path bike = file.resolveSibling("bike.csv");
        if (!Files.isRegularFile(bike, LinkOption.NOFOLLOW_LINKS) || Files.size(bike) > 10000000) return;
        byte[] bikes = Files.readAllBytes(bike);
        String bikeText = new String(bikes, StandardCharsets.UTF_8);
        if (PRIVATE.matcher(bikeText).find()
                || !bikeText.lines().findFirst().orElse("").equals("sourceBikeId,bikeType,devicePublicKey")) return;
        int count = Math.toIntExact(
                new String(bikes, StandardCharsets.UTF_8).lines().count() - 1);
        if (count == 0) {
            if (!new String(bikes, StandardCharsets.UTF_8).strip().equals("sourceBikeId,bikeType,devicePublicKey"))
                return;
            if (stations == 0) return;
        } else {
            var report = AssetCsv.validate(bikes, "BIKE", region, areas, count);
            if (!report.problems().isEmpty()) return;
            var known = db.sql(
                            "select legacy_asset_id from asset_identity where source_system_id=? and asset_kind='BIKE' and valid_from<=now() and (valid_until is null or valid_until>now())")
                    .param(m.sourceSystemId())
                    .query(String.class)
                    .set();
            if (report.rows().stream().anyMatch(r -> known.contains(r.key()))) return;
        }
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
        if (!receive.waiting(manifest)) receive.execute(manifest, prefix);
    }

    private static Set<String> allowed() {
        var keys = new HashSet<>(AssetCsv.STATION);
        keys.add("operatingHours");
        keys.add("closedDays");
        return keys;
    }
}
