package com.moduta.simulator.application.device;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.simulator.application.device.dto.LoadDeviceKeysCommand;
import com.moduta.simulator.application.device.dto.LoadDeviceKeysResult;
import com.moduta.simulator.domain.SimulatorErrorCode;
import com.moduta.simulator.domain.action.ConsoleAction;
import com.moduta.simulator.domain.action.ConsoleActionRepository;
import com.moduta.simulator.domain.action.ConsoleActionType;
import com.moduta.simulator.domain.action.ConsoleTargetType;
import com.moduta.simulator.domain.copy.BikeCopyRepository;
import com.moduta.simulator.domain.device.DeviceKeyFile;
import com.moduta.simulator.domain.device.DeviceKeyRow;
import com.moduta.simulator.domain.device.DeviceSecretCipher;
import com.moduta.simulator.domain.device.KeyFileError;
import com.moduta.simulator.domain.device.KeyFileError.Reason;
import com.moduta.simulator.domain.device.KeyFileRejectedException;
import com.moduta.simulator.domain.device.LoadedDevice;
import com.moduta.simulator.domain.device.VirtualDeviceRepository;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-SIM-01 단말 키 적재. 파일의 모든 행이 맞을 때만 가상 단말을 만들고, 같은 공개키의 자전거가 있으면 바로 연결한다.
 *
 * <p>행마다 키를 계산하고 암호화하는 데 수십 초가 걸릴 수 있어 트랜잭션을 열기 전에 끝낸다. 그동안 DB 연결과 자전거 사본의 잠금을 잡지 않는다.
 */
@Service
@RequiredArgsConstructor
public class LoadDeviceKeys {

    private final VirtualDeviceRepository devices;
    private final BikeCopyRepository bikes;
    private final ConsoleActionRepository actions;
    private final DeviceSecretCipher cipher;
    private final BusinessNumbers numbers;
    private final TransactionTemplate transaction;
    private final Clock clock;

    /**
     * 파일 하나를 적재한다.
     *
     * @throws KeyFileRejectedException 틀린 행이 있거나(E1) 이미 적재한 공개키가 있을 때(E2)
     */
    public LoadDeviceKeysResult execute(LoadDeviceKeysCommand command) {
        List<DeviceKeyRow> rows = DeviceKeyFile.read(command.getFile());
        List<LoadedDevice> loaded = rows.stream()
                .map(row -> LoadedDevice.create(numbers.next(), row, cipher))
                .toList();
        return Objects.requireNonNull(transaction.execute(status -> load(command.getOperatorId(), rows, loaded)));
    }

    private LoadDeviceKeysResult load(String operatorId, List<DeviceKeyRow> rows, List<LoadedDevice> loaded) {
        // 같은 파일이 동시에 두 번 와도 여기서 줄을 서므로 나중 것은 아래에서 겹침으로 거절된다
        bikes.lockAgainstChanges();
        rejectLoaded(rows);
        OffsetDateTime now = OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
        devices.insertAll(loaded, now);
        int linked = devices.linkWaiting(
                loaded.stream().map(LoadedDevice::getDeviceId).toList(), now);
        LoadDeviceKeysResult result = LoadDeviceKeysResult.builder()
                .loadedCount(loaded.size())
                .linkedCount(linked)
                .waitingCount(loaded.size() - linked)
                .build();
        actions.insertAll(List.of(new ConsoleAction(
                operatorId,
                ConsoleActionType.KEY_LOAD,
                ConsoleTargetType.NONE,
                null,
                null,
                Map.of(
                        "loadedCount", result.getLoadedCount(),
                        "linkedCount", result.getLinkedCount(),
                        "waitingCount", result.getWaitingCount()),
                now)));
        return result;
    }

    private void rejectLoaded(List<DeviceKeyRow> rows) {
        Set<String> loaded = new HashSet<>(devices.findLoaded(
                rows.stream().map(DeviceKeyRow::getFingerprint).toList()));
        if (!loaded.isEmpty()) {
            throw new KeyFileRejectedException(
                    SimulatorErrorCode.SIM_KEY_DUPLICATED,
                    rows.stream()
                            .filter(row -> loaded.contains(row.getFingerprint()))
                            .map(row -> new KeyFileError(row.getRow(), Reason.ALREADY_LOADED))
                            .toList());
        }
    }
}
