package com.moduta.common.web.auth;

import com.moduta.common.core.deployment.DeploymentNames;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;

/** 부른 배포 단위의 토큰이 맞는지 확인한다. 해시 목록이 바뀌면 다시 띄우지 않고 읽는다. */
final class InternalTokenVerifier implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(InternalTokenVerifier.class);

    private final ScheduledExecutorService refresher = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("internal-token-hashes").factory());

    private volatile Map<String, List<String>> hashes;

    InternalTokenVerifier(InternalAuthProperties properties) {
        Path dir = properties.tokenHashesDir();
        Map<String, String> fixed = properties.tokenHashes();
        if (dir != null && fixed == null) {
            hashes = read(dir, Map.of());
        } else if (dir == null && fixed != null) {
            hashes = parse(fixed);
        } else {
            throw new IllegalStateException(
                    "moduta.internal.token-hashes-dir(배포)와 moduta.internal.token-hashes(로컬, 시험) 중 하나만 넣어야 합니다");
        }
        if (hashes.isEmpty()) {
            throw new IllegalStateException("내부 토큰 해시 목록이 비어 있습니다");
        }
        log.info("내부 토큰 해시 목록을 읽었습니다: {}", summary(hashes));
        if (dir != null) {
            // 위에서 실패하면 destroy()를 부를 곳이 없으므로 확인을 모두 마친 뒤 예약한다
            long interval = properties.refreshInterval().toMillis();
            var unused =
                    refresher.scheduleWithFixedDelay(() -> refresh(dir), interval, interval, TimeUnit.MILLISECONDS);
        }
    }

    boolean matches(DeploymentNames caller, String token) {
        byte[] actual = sha256(token).getBytes(StandardCharsets.US_ASCII);
        boolean matched = false;
        for (String expected : hashes.getOrDefault(caller.address(), List.of())) {
            matched |= MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII), actual);
        }
        return matched;
    }

    void refresh(Path dir) {
        try {
            Map<String, List<String>> latest = read(dir, hashes);
            if (latest.isEmpty()) {
                log.warn("내부 토큰 해시 폴더가 비어 있어 앞서 읽은 목록을 계속 씁니다");
            } else if (!latest.equals(hashes)) {
                hashes = latest;
                // 토큰을 바꿀 때 모든 pod가 새 목록을 읽었는지, 옛 해시를 버렸는지 이 줄로 확인한다. 해시의 앞 8자리만 남긴다
                log.info("내부 토큰 해시 목록이 바뀌어 다시 읽었습니다: {}", summary(latest));
            }
        } catch (RuntimeException e) {
            log.warn("내부 토큰 해시 목록을 다시 읽지 못해 앞서 읽은 목록을 계속 씁니다", e);
        }
    }

    @Override
    public void destroy() {
        refresher.shutdownNow();
    }

    /** 잘못된 파일 하나가 다른 서비스의 토큰 교체와 폐기를 막지 않게, 그 파일만 앞서 읽은 값을 쓴다. */
    private static Map<String, List<String>> read(Path dir, Map<String, List<String>> previous) {
        Map<String, List<String>> values = new TreeMap<>();
        try (Stream<Path> files = Files.list(dir)) {
            // Kubernetes가 만드는 ..data, ..2026_… 항목은 건너뛴다
            for (Path file : files.filter(f -> !f.getFileName().toString().startsWith("."))
                    .toList()) {
                String address = file.getFileName().toString();
                try {
                    values.put(address, parse(address, Files.readString(file)));
                } catch (IOException | IllegalStateException e) {
                    List<String> last = previous.get(address);
                    if (last != null) {
                        values.put(address, last);
                    }
                    log.error(
                            "내부 토큰 해시 파일을 읽지 못했습니다: {}. {}",
                            address,
                            last == null ? "이 서비스의 호출을 거절합니다" : "앞서 읽은 해시를 계속 씁니다",
                            e);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("내부 토큰 해시 폴더를 읽지 못했습니다: " + dir, e);
        }
        return values;
    }

    private static Map<String, List<String>> parse(Map<String, String> values) {
        Map<String, List<String>> parsed = new TreeMap<>();
        values.forEach((address, value) -> parsed.put(address, parse(address, value)));
        return parsed;
    }

    private static List<String> parse(String address, String value) {
        List<String> list = List.of(value.strip().split("[\\s,]+"));
        for (String hash : list) {
            if (!hash.matches("[0-9a-f]{64}")) {
                throw new IllegalStateException(address + "의 내부 토큰 해시가 비었거나 소문자 SHA-256 형식이 아닙니다");
            }
        }
        return list;
    }

    private static Map<String, List<String>> summary(Map<String, List<String>> hashes) {
        Map<String, List<String>> summary = new TreeMap<>();
        hashes.forEach((address, list) ->
                summary.put(address, list.stream().map(h -> h.substring(0, 8)).toList()));
        return summary;
    }

    private static String sha256(String token) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
