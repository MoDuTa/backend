package com.moduta.integration.infra;

import com.moduta.integration.application.*;
import java.io.IOException;
import java.nio.file.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** F-ITG-01 로컬 검증용 읽기 전용 저장소. 게시 목록을 검색하지 않는다. */
@Component
@Profile({"local", "test"})
@ConditionalOnProperty("moduta.assets.notice-root")
public class LocalNoticeStore implements AssetNotice.Store {
    private final Path root;
    private final JsonMapper json;
    private final AssetPermission permission;

    public LocalNoticeStore(
            @Value("${moduta.assets.notice-root}") String root, JsonMapper json, AssetPermission permission) {
        this.root = Path.of(root).toAbsolutePath().normalize();
        this.json = json;
        this.permission = permission;
    }

    private byte[] readFile(Path file, int limit, String hash) throws IOException {
        if (!file.toRealPath().startsWith(root.toRealPath()) || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
            throw new IllegalArgumentException("경로");
        try (var in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            byte[] body = in.readNBytes(limit + 1);
            if (body.length > limit || !hash.equals(ReceiveAssets.digest(body)))
                throw new IllegalArgumentException("자료 불일치");
            return body;
        }
    }

    @Override
    public ReceiveAssets.Manifest read(String key, String sha256) throws IOException {
        Path file = root.resolve(key);
        for (Path p = file; p != null && !root.equals(p); p = p.getParent())
            if (Files.isSymbolicLink(p)) throw new IllegalArgumentException("경로");
        byte[] body = readFile(file, 65536, sha256);
        try {
            var m = json.readValue(body, ReceiveAssets.Manifest.class);
            ReceiveAssets.validate(m, permission.region());
            for (var entry : m.files()) {
                if (readFile(file.resolveSibling(entry.name()), (int) entry.bytes(), entry.sha256()).length
                        != entry.bytes()) throw new IllegalArgumentException("자료 크기");
            }
            return m;
        } catch (tools.jackson.core.JacksonException | NullPointerException e) {
            throw new IllegalArgumentException("목록 형식", e);
        }
    }
}
