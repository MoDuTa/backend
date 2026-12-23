package com.moduta.common.event;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.DefaultApplicationArguments;

class ToolArgumentsTest {

    @Test
    @DisplayName("설계 4.12 도구의 옵션과 이름에 점이 있는 설정은 받는다")
    void acceptsOptionsAndSettings() {
        assertThatCode(() -> check(
                        "--topic=a",
                        "--topic=b",
                        "--moduta.tenant-id=001",
                        "--logging.level.com.moduta.Foo=INFO",
                        "--spring.datasource.password=a=b.c"))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "--topic",
                "--topic=",
                "--dry-run",
                "--topics=비밀",
                "--password=비밀",
                "--spring.datasource.password",
                "-spring.datasource.password=비밀",
                "spring.datasource.password=비밀",
                "비밀"
            })
    @DisplayName("설계 4.12 모르는 인자와 값이 빠진 옵션은 거절하고, 비밀값일 수 있는 내용은 알리지 않는다")
    void refusesUnknownArguments(String wrong) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> check("--topic=a", wrong))
                .withMessage("2번째 인자를 알 수 없거나 값이 빠졌습니다");
    }

    private static void check(String... arguments) {
        ToolArguments.check(new DefaultApplicationArguments(arguments), "--topic=.+");
    }
}
