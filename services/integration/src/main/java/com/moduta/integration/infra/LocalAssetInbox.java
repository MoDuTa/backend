package com.moduta.integration.infra;

import com.moduta.integration.application.AssetPermission;
import com.moduta.integration.application.ReceiveAssets;
import com.moduta.integration.application.ReceiveAssets.Manifest;
import java.io.IOException;
import java.nio.file.*;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** 로컬에서는 승인 경로의 파일 묶음을 먼저 놓고 manifest.json을 마지막에 게시한다. */
@Slf4j
@Component
@Profile("local")
@ConditionalOnProperty("moduta.assets.inbox")
public class LocalAssetInbox {
    private final Path root;
    private final ReceiveAssets assets;
    private final AssetPermission permission;
    private final JsonMapper json;
    private final ConcurrentHashMap<Path, String> handled = new ConcurrentHashMap<>();

    public LocalAssetInbox(
            @Value("${moduta.assets.inbox}") String path,
            ReceiveAssets assets,
            AssetPermission permission,
            JsonMapper json) {
        this.root = Path.of(path).toAbsolutePath().normalize();
        this.assets = assets;
        this.permission = permission;
        this.json = json;
    }

    @Scheduled(fixedDelayString = "${moduta.assets.poll-ms:30000}")
    public void poll() throws IOException {
        Path scope = root.resolve(permission.region()).resolve("assets");
        if (!Files.isDirectory(scope, LinkOption.NOFOLLOW_LINKS)
                || !scope.toRealPath().startsWith(root.toRealPath())) return;
        try (var files = Files.find(scope, 5, (p, a) -> a.isRegularFile() && p.endsWith("manifest.json"))) {
            files.forEach(p -> {
                try {
                    accept(p);
                } catch (IOException | RuntimeException e) {
                    String bundle = p.getNameCount() > 1
                            ? p.getName(p.getNameCount() - 2).toString()
                            : "";
                    String reason = switch (String.valueOf(e.getMessage())) {
                        case "목록 크기",
                                "경로",
                                "자료 불일치",
                                "다른 지역 또는 만료",
                                "자료 구분값",
                                "자산 종류",
                                "파일 조건",
                                "파일 묶음",
                                "승인 설정 없음",
                                "동일 판 내용 충돌",
                                "관할 불일치",
                                "지자체 원본 불완전",
                                "현재 지자체 자산 접수 불가" -> e.getMessage();
                        default -> e instanceof IOException ? "파일 읽기 실패" : "목록 해석 또는 접수 처리 실패";
                    };
                    log.warn(
                            "자산 접수 보류 묶음={} 사유={} ({})",
                            bundle.matches("[a-zA-Z0-9_-]{1,40}") ? bundle : "형식 오류",
                            reason,
                            e.getClass().getSimpleName());
                }
            });
        }
    }

    private void accept(Path p) throws IOException {
        if (Files.size(p) > 65536) throw new IllegalArgumentException("목록 크기");
        byte[] body = Files.readAllBytes(p);
        String fingerprint = ReceiveAssets.digest(body);
        if (fingerprint.equals(handled.get(p))) return;
        Manifest m = json.readValue(body, Manifest.class);
        ReceiveAssets.validate(m, permission.region());
        String prefix = m.tenantId() + "/assets/" + m.kind().toLowerCase(java.util.Locale.ROOT) + "/" + m.legacyOrgId();
        if (!root.resolve(prefix)
                .resolve(m.sourceVersion())
                .resolve(m.bundleId())
                .equals(p.getParent())) throw new IllegalArgumentException("경로");
        if (assets.waiting(m)) return;
        for (var file : m.files()) {
            Path f = p.resolveSibling(file.name());
            if (!Files.isRegularFile(f, LinkOption.NOFOLLOW_LINKS)
                    || Files.size(f) != file.bytes()
                    || !ReceiveAssets.digest(Files.readAllBytes(f)).equals(file.sha256()))
                throw new IllegalArgumentException("자료 불일치");
        }
        String id = assets.execute(m, prefix);
        handled.put(p, fingerprint);
        log.info("자산 완료 목록 접수 {}", id);
    }
}
