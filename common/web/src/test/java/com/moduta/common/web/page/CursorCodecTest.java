package com.moduta.common.web.page;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.error.CommonErrorCodes;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.core.service.ServiceModule;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class CursorCodecTest {

    private final CursorCodec cursors = new CursorCodec(new JsonMapper(), CommonErrorCodes.of(ServiceModule.REPORT));

    record Key(Instant createdAt, String id) {}

    @Test
    @DisplayName("한 줄 더 읽은 결과로 다음 쪽을 가리고, 커서에서 같은 정렬 키를 꺼낸다")
    void roundTrips() {
        Instant at = Instant.parse("2026-12-22T00:00:00.123456Z");
        List<Key> rows = List.of(new Key(at, "3"), new Key(at, "2"), new Key(at, "1"));

        PageSlice<Key, Key> first = PageSlice.of(rows, 2, row -> row);
        String cursor = cursors.encode(first.nextKey(), "OPEN");

        assertThat(first.items()).hasSize(2);
        assertThat(cursors.decode(cursor, Key.class, "OPEN")).isEqualTo(new Key(at, "2"));
    }

    @Test
    @DisplayName("마지막 쪽이면 커서가 없고, 첫 쪽 요청에는 키가 없다")
    void handlesBothEnds() {
        PageSlice<String, String> last = PageSlice.of(List.of("a", "b"), 2, row -> row);

        assertThat(cursors.encode(last.nextKey())).isNull();
        assertThat(cursors.decode(null, Key.class)).isNull();
    }

    @Test
    @DisplayName("조건을 바꾸고 앞 조건의 커서를 다시 쓰면 거절한다")
    void rejectsCursorOfOtherConditions() {
        String cursor = cursors.encode(new Key(Instant.EPOCH, "1"), "OPEN", null);

        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> cursors.decode(cursor, Key.class, "CLOSED", null))
                .satisfies(e -> assertThat(e.getErrorCode().name()).isEqualTo("RPT_INVALID_CURSOR"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"!!", "abc", "bnVsbA", "e30", "W10"})
    @DisplayName("서버가 주지 않은 문자열이면 거절한다")
    void rejectsForgedCursor(String cursor) {
        assertThatExceptionOfType(BusinessException.class).isThrownBy(() -> cursors.decode(cursor, Key.class));
    }
}
