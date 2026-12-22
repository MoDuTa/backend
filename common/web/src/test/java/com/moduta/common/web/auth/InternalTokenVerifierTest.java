package com.moduta.common.web.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.moduta.common.core.deployment.DeploymentNames;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class InternalTokenVerifierTest {

    private static final DeploymentNames BILLING = DeploymentNames.central("billing");
    private static final DeploymentNames TENANT = DeploymentNames.central("tenant");

    @TempDir
    Path dir;

    @Test
    @DisplayName("설계 7.5 토큰을 바꾸는 동안 한 서비스의 옛 해시와 새 해시를 함께 받고, 지우면 옛 토큰을 거절한다")
    void acceptsTwoHashesWhileRotating() throws Exception {
        write("billing.central", hash("old"));
        InternalTokenVerifier verifier = verifier(Duration.ofHours(1));

        write("billing.central", hash("old") + "\n" + hash("new") + "\n");
        verifier.refresh(dir);
        assertThat(verifier.matches(BILLING, "old")).isTrue();
        assertThat(verifier.matches(BILLING, "new")).isTrue();

        write("billing.central", hash("new"));
        verifier.refresh(dir);
        assertThat(verifier.matches(BILLING, "old")).isFalse();
        assertThat(verifier.matches(BILLING, "new")).isTrue();
        verifier.destroy();
    }

    @Test
    @DisplayName("설계 7.5 요청이 없어도 정한 간격마다 폴더를 다시 읽는다")
    void refreshesPeriodically() throws Exception {
        write("billing.central", hash("old"));
        InternalTokenVerifier verifier = verifier(Duration.ofMillis(50));

        write("billing.central", hash("new"));

        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!verifier.matches(BILLING, "new") && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertThat(verifier.matches(BILLING, "new")).isTrue();
        verifier.destroy();
    }

    @Test
    @DisplayName("설계 7.5 다시 읽다가 실패하거나 비어 있으면 앞서 읽은 목록을 계속 쓴다")
    void keepsLastGoodList() throws Exception {
        write("billing.central", hash("old"));
        write("..data", "Kubernetes가 만드는 항목");
        InternalTokenVerifier verifier = verifier(Duration.ofHours(1));

        write("billing.central", "해시가 아님");
        verifier.refresh(dir);
        assertThat(verifier.matches(BILLING, "old")).isTrue();

        Files.delete(dir.resolve("billing.central"));
        verifier.refresh(dir);
        assertThat(verifier.matches(BILLING, "old")).isTrue();
        verifier.destroy();
    }

    @Test
    @DisplayName("설계 7.5 파일 하나가 잘못되거나 비어도 나머지 서비스의 옛 해시는 버린다")
    void refreshesOthersWhenOneFileIsBroken() throws Exception {
        write("billing.central", hash("old"));
        write("tenant.central", hash("t"));
        InternalTokenVerifier verifier = verifier(Duration.ofHours(1));

        for (String broken : List.of("해시가 아님", "\n")) {
            write("tenant.central", broken);
            write("billing.central", hash("new " + broken));
            verifier.refresh(dir);

            assertThat(verifier.matches(BILLING, "old")).isFalse();
            assertThat(verifier.matches(BILLING, "new " + broken)).isTrue();
            assertThat(verifier.matches(TENANT, "t")).isTrue();
        }

        Files.delete(dir.resolve("tenant.central"));
        verifier.refresh(dir);
        assertThat(verifier.matches(TENANT, "t")).isFalse();
        verifier.destroy();
    }

    @Test
    @DisplayName("설계 7.5 잘못된 파일이 있어도 그 서비스만 거절하고 뜬다")
    void startsWithoutBrokenFile() throws Exception {
        write("billing.central", hash("b"));
        write("tenant.central", "해시가 아님");

        InternalTokenVerifier verifier = verifier(Duration.ofHours(1));

        assertThat(verifier.matches(BILLING, "b")).isTrue();
        assertThat(verifier.matches(TENANT, "해시가 아님")).isFalse();
        verifier.destroy();
    }

    @Test
    @DisplayName("설계 7.5 해시 목록이 없거나 비어 있으면 서비스를 띄우지 않는다")
    void refusesToStartWithoutHashes() {
        assertThatIllegalStateException()
                .isThrownBy(
                        () -> new InternalTokenVerifier(new InternalAuthProperties(null, null, Duration.ofMinutes(1))));
        assertThatIllegalStateException().isThrownBy(() -> verifier(Duration.ofMinutes(1)));
        assertThatIllegalStateException()
                .isThrownBy(() -> new InternalTokenVerifier(
                        new InternalAuthProperties(null, Map.of("billing.central", "plain"), Duration.ofMinutes(1))));
    }

    @Test
    @DisplayName("설계 7.5 띄우지 못했으면 다시 읽는 작업도 남기지 않는다")
    void leavesNoRefresherWhenStartFails() throws Exception {
        write("billing.central", "해시가 아님");
        Set<Thread> before = refreshers();

        assertThatIllegalStateException().isThrownBy(() -> verifier(Duration.ofMillis(10)));

        assertThat(before).containsAll(refreshers());
    }

    private static Set<Thread> refreshers() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.getName().equals("internal-token-hashes"))
                .collect(Collectors.toSet());
    }

    private InternalTokenVerifier verifier(Duration interval) {
        return new InternalTokenVerifier(new InternalAuthProperties(dir, null, interval));
    }

    private void write(String name, String content) throws IOException {
        Files.writeString(dir.resolve(name), content);
    }

    private static String hash(String token) throws Exception {
        return HexFormat.of()
                .formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
    }
}
