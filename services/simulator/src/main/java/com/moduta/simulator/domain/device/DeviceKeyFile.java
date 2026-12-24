package com.moduta.simulator.domain.device;

import com.moduta.common.core.error.BusinessException;
import com.moduta.simulator.domain.SimulatorErrorCode;
import com.moduta.simulator.domain.device.KeyFileError.Reason;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** 단말 키 파일(F-SIM-01). 첫 줄은 열 이름이고 그 뒤 한 줄이 공개키와 개인키 한 쌍인 CSV다. */
public final class DeviceKeyFile {

    static final int MAX_BYTES = 10_000_000;

    private static final String HEADER = "publicKey,privateKey";

    private DeviceKeyFile() {}

    /**
     * 파일 전체를 확인한다. 행마다 키를 계산하므로 행이 많으면 수십 초가 걸린다.
     *
     * @throws BusinessException CSV가 아니거나 비었거나 너무 클 때
     * @throws KeyFileRejectedException 틀린 행이 하나라도 있을 때. 틀린 행을 모두 담는다
     */
    public static List<DeviceKeyRow> read(byte[] content) {
        List<String> lines = lines(content);
        List<DeviceKeyRow> rows = new ArrayList<>(lines.size());
        List<KeyFileError> errors = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 1; i < lines.size(); i++) {
            int number = i + 1;
            byte @Nullable [][] keys = decode(lines.get(i));
            if (keys == null) {
                errors.add(new KeyFileError(number, Reason.FORMAT));
                continue;
            }
            if (!Arrays.equals(Ed25519Keys.publicKeyOf(keys[1]), keys[0])) {
                errors.add(new KeyFileError(number, Reason.KEY_PAIR_MISMATCH));
                continue;
            }
            String fingerprint = KeyFingerprint.of(keys[0]);
            if (!seen.add(fingerprint)) {
                errors.add(new KeyFileError(number, Reason.DUPLICATED_IN_FILE));
                continue;
            }
            rows.add(new DeviceKeyRow(number, keys[0], keys[1], fingerprint));
        }
        if (!errors.isEmpty()) {
            throw new KeyFileRejectedException(SimulatorErrorCode.SIM_KEY_FILE_INVALID, errors);
        }
        return rows;
    }

    private static List<String> lines(byte[] content) {
        if (content.length > MAX_BYTES) {
            throw new BusinessException(SimulatorErrorCode.SIM_INVALID_REQUEST);
        }
        String text;
        try {
            text = StandardCharsets.UTF_8
                    .newDecoder()
                    .decode(ByteBuffer.wrap(content))
                    .toString();
        } catch (CharacterCodingException e) {
            throw new BusinessException(SimulatorErrorCode.SIM_INVALID_REQUEST);
        }
        // 엑셀이 파일 앞에 붙이는 표시
        List<String> lines =
                (text.startsWith("\uFEFF") ? text.substring(1) : text).lines().toList();
        if (lines.size() < 2 || !lines.getFirst().equals(HEADER)) {
            throw new BusinessException(SimulatorErrorCode.SIM_INVALID_REQUEST);
        }
        return lines;
    }

    /** 공개키와 개인키. 형식이 틀리면 null. */
    private static byte @Nullable [][] decode(String line) {
        String[] columns = line.split(",", -1);
        if (columns.length != 2) {
            return null;
        }
        byte @Nullable [] publicKey = KeyText.decode(columns[0]);
        byte @Nullable [] privateKey = KeyText.decode(columns[1]);
        return publicKey == null || privateKey == null ? null : new byte[][] {publicKey, privateKey};
    }
}
