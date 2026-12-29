package com.moduta.integration.infra;

import com.moduta.integration.application.ValidateAssets;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile("local")
@ConditionalOnProperty("moduta.assets.validation-root")
@Slf4j
class LocalAssetValidation {
    private final Path root;
    private final Set<String> areas;
    private final ValidateAssets validator;
    private final JdbcClient db;

    LocalAssetValidation(
            @Value("${moduta.assets.validation-root}") String root,
            @Value("${moduta.assets.approved-areas:}") String areas,
            ValidateAssets validator,
            JdbcClient db) {
        this.root = Path.of(root).toAbsolutePath().normalize();
        this.areas = areas.isBlank() ? Set.of() : Set.copyOf(Arrays.asList(areas.split(",")));
        this.validator = validator;
        this.db = db;
    }

    @Scheduled(fixedDelayString = "PT30S")
    public void execute() {
        for (var id : db.sql(
                        "select submission_id from asset_submission where status='RECEIVED' or (status='VALIDATING' and next_attempt_at<=now()) order by accepted_at limit 10")
                .query(String.class)
                .list()) {
            try {
                validator.execute(id, this::read, areas);
            } catch (IOException e) {
                log.warn("자산 자료 확인 보류 제출 번호={}", id);
            }
        }
    }

    private byte[] read(String ref, long length) throws IOException {
        Path file = root.resolve(ref).normalize();
        if (!file.startsWith(root)
                || !file.toRealPath().startsWith(root.toRealPath())
                || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException("경로");
        try (var stream = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            return stream.readNBytes(Math.toIntExact(length) + 1);
        }
    }
}
