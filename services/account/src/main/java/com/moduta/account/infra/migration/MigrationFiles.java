package com.moduta.account.infra.migration;

import static com.moduta.account.domain.AccountError.*;

import java.io.IOException;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-29 이관 회원 일괄 등록. Account 전용 읽기 전용 버킷 마운트의 목록과 개별 객체만 허용한다. */
@Component
@RequiredArgsConstructor
public class MigrationFiles {
    private final Environment env;
    private final JsonMapper json;

    public record Manifest(
            String legacyOrgId, String sourceVersion, List<String> sourceSystemIds, List<Entry> members) {}

    public record Entry(
            String sourceSystemId,
            String legacyMemberId,
            @Nullable String issueSeq,
            String memberDataRef,
            String sha256) {}

    public record Member(
            String sourceSystemId,
            String legacyMemberId,
            @Nullable String issueSeq,
            @Nullable String phone,
            @Nullable String name,
            @Nullable String birthDate) {
        @Override
        public String toString() {
            return "Member[redacted]";
        }
    }

    public record MemberFile(Member member, String checksum) {}

    private byte[] read(String tenant, String ref, boolean manifest) {
        String bucket = env.getProperty("moduta.account.migration.bucket", "");
        String mount = env.getProperty("moduta.account.migration.root", "");
        if (bucket.isBlank() || mount.isBlank()) throw ACC_MIGRATION_SOURCE_UNAVAILABLE.failure();
        String prefix = "s3://" + bucket + "/" + tenant + "/account/members/";
        String suffix =
                manifest ? "manifest\\.json" : "records/[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}\\.json";
        if (!tenant.matches("[0-9]{3}")
                || tenant.equals("000")
                || ref == null
                || ref.length() > 200
                || !ref.startsWith(prefix)
                || !ref.substring(prefix.length()).matches("(?:[A-Za-z0-9_-]{1,20}/){3}" + suffix))
            throw ACC_MIGRATION_SCOPE_MISMATCH.failure();
        try {
            Path root = Path.of(mount).toRealPath().resolve(tenant + "/account/members");
            Path file = root.resolve(ref.substring(prefix.length())).toRealPath();
            if (!file.startsWith(root)) throw ACC_MIGRATION_SCOPE_MISMATCH.failure();
            return Files.readAllBytes(file);
        } catch (IOException e) {
            throw ACC_MIGRATION_SOURCE_UNAVAILABLE.failure();
        }
    }

    public Manifest manifest(String tenant, String ref) {
        var bytes = read(tenant, ref, true);
        try {
            return Objects.requireNonNull(json.readValue(bytes, Manifest.class));
        } catch (RuntimeException e) {
            throw ACC_MIGRATION_SCOPE_MISMATCH.failure();
        }
    }

    public MemberFile member(String tenant, String ref) {
        var bytes = read(tenant, ref, false);
        try {
            return new MemberFile(
                    Objects.requireNonNull(json.readValue(bytes, Member.class)),
                    HexFormat.of()
                            .formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
        } catch (RuntimeException | NoSuchAlgorithmException e) {
            throw ACC_MIGRATION_SCOPE_MISMATCH.failure();
        }
    }
}
