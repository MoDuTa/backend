package com.moduta.statistics.domain.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AnonKeyHasherTest {

    private static final String SALT_A = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";
    private static final String SALT_B = "ZmVkY2JhOTg3NjU0MzIxMGZlZGNiYTk4NzY1NDMyMTA=";

    @Test
    @DisplayName("R-STT-02, D-STT-07 동일 이용자 ID는 32바이트 결정적 익명 키를 생성하고 원문을 포함하지 않는다")
    void producesDeterministic32ByteHash() {
        AnonKeyHasher hasher = new AnonKeyHasher(SALT_A);

        byte[] first = hasher.hash("user-001");
        byte[] second = hasher.hash("user-001");
        byte[] other = hasher.hash("user-002");

        assertThat(first).hasSize(32).isEqualTo(second);
        assertThat(other).hasSize(32).isNotEqualTo(first);
        assertThat(new AnonKeyHasher(SALT_B).hash("user-001")).isNotEqualTo(first);
    }

    @Test
    @DisplayName("D-STT-07 솔트가 없거나 32바이트 Base64가 아니면 해시 생성을 차단한다")
    void rejectsMissingOrInvalidSalt() {
        assertThatThrownBy(() -> new AnonKeyHasher(null).hash("user-001")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new AnonKeyHasher("   ").hash("user-001")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new AnonKeyHasher("c2hvcnQ=").hash("user-001"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new AnonKeyHasher("not-base64!!!").hash("user-001"))
                .isInstanceOf(IllegalStateException.class);
    }
}
