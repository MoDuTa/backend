package com.moduta.simulator.domain.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.moduta.common.core.error.BusinessException;
import com.moduta.simulator.domain.SimulatorErrorCode;
import com.moduta.simulator.domain.device.KeyFileError.Reason;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DeviceKeyFileTest {

    private static final String HEADER = "publicKey,privateKey\n";

    @Test
    @DisplayName("F-SIM-01 2단계 RFC 8032 시험 값의 개인키와 공개키를 짝으로 본다")
    void acceptsPublishedVector() {
        // RFC 8032 7.1 TEST 1. JDK의 키 생성 방식이 바뀌면 여기서 드러난다
        String privateKey = base64("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60");
        String publicKey = base64("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a");

        List<DeviceKeyRow> rows = read(HEADER + publicKey + "," + privateKey);

        assertThat(rows).singleElement().satisfies(row -> {
            assertThat(row.getRow()).isEqualTo(2);
            assertThat(row.getPublicKey()).isEqualTo(Base64.getDecoder().decode(publicKey));
            assertThat(row.getPrivateKey()).isEqualTo(Base64.getDecoder().decode(privateKey));
        });
    }

    @Test
    @DisplayName("F-SIM-01 E1 틀린 행을 모두 줄 번호와 이유로 알린다")
    void reportsEveryWrongRow() {
        TestKeys first = TestKeys.create();
        TestKeys second = TestKeys.create();
        String file = HEADER
                + String.join(
                        "\n",
                        first.line(),
                        "short,key",
                        first.publicKey() + "," + second.privateKey(),
                        first.line(),
                        second.line() + ",extra",
                        "",
                        second.line());

        KeyFileRejectedException e = catchThrowableOfType(KeyFileRejectedException.class, () -> read(file));

        assertThat(e.getErrorCode()).isEqualTo(SimulatorErrorCode.SIM_KEY_FILE_INVALID);
        assertThat(e.getDetails())
                .containsExactly(
                        new KeyFileError(3, Reason.FORMAT),
                        new KeyFileError(4, Reason.KEY_PAIR_MISMATCH),
                        new KeyFileError(5, Reason.DUPLICATED_IN_FILE),
                        new KeyFileError(6, Reason.FORMAT),
                        new KeyFileError(7, Reason.FORMAT));
    }

    @Test
    @DisplayName("F-SIM-01 E1 44자여도 32바이트의 Base64가 아니면 형식 오류다")
    void rejectsWrongLengthKey() {
        TestKeys keys = TestKeys.create();
        String longer = Base64.getEncoder().encodeToString(new byte[33]);
        String notBase64 = "*".repeat(44);

        KeyFileRejectedException e = catchThrowableOfType(
                KeyFileRejectedException.class,
                () -> read(HEADER + longer + "," + keys.privateKey() + "\n" + keys.publicKey() + "," + notBase64));

        assertThat(e.getDetails()).extracting(KeyFileError::reason).containsExactly(Reason.FORMAT, Reason.FORMAT);
    }

    @Test
    @DisplayName("API-SIM-01 엑셀이 저장한 파일(BOM, CRLF)도 읽는다")
    void readsExcelFile() {
        TestKeys keys = TestKeys.create();

        assertThat(read("\uFEFFpublicKey,privateKey\r\n" + keys.line() + "\r\n"))
                .hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"", "publicKey,privateKey", "publicKey,privateKey\n", "privateKey,publicKey\na,b", "a,b\nc,d"})
    @DisplayName("API-SIM-01 비었거나 열 이름이 다르면 파일 전체를 거절한다")
    void rejectsOtherFile(String content) {
        assertInvalid(content.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("API-SIM-01 UTF-8이 아니면 파일 전체를 거절한다")
    void rejectsOtherEncoding() {
        assertInvalid((HEADER + "키,값").getBytes(Charset.forName("EUC-KR")));
    }

    @Test
    @DisplayName("API-SIM-01 10,000,000바이트를 넘으면 거절한다")
    void rejectsLargeFile() {
        byte[] file = Arrays.copyOf(TestKeys.file(TestKeys.create()), DeviceKeyFile.MAX_BYTES + 1);

        assertInvalid(file);
    }

    private static List<DeviceKeyRow> read(String content) {
        return DeviceKeyFile.read(content.getBytes(StandardCharsets.UTF_8));
    }

    private static void assertInvalid(byte[] file) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> DeviceKeyFile.read(file))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(SimulatorErrorCode.SIM_INVALID_REQUEST));
    }

    private static String base64(String hex) {
        return Base64.getEncoder().encodeToString(HexFormat.of().parseHex(hex));
    }
}
