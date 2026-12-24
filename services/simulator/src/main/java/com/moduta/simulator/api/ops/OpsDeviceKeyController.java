package com.moduta.simulator.api.ops;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.simulator.api.ops.dto.LoadDeviceKeysResponse;
import com.moduta.simulator.api.ops.dto.ReplaceServerKeysRequest;
import com.moduta.simulator.api.ops.dto.ReplaceServerKeysResponse;
import com.moduta.simulator.api.ops.mapper.OpsDeviceApiMapper;
import com.moduta.simulator.application.device.LoadDeviceKeys;
import com.moduta.simulator.application.device.ReplaceServerKeys;
import com.moduta.simulator.application.device.dto.LoadDeviceKeysCommand;
import jakarta.validation.Valid;
import java.io.IOException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** F-SIM-01 단말 키 적재. ROOT만 쓰고, 역할은 Gateway가 확인한다. */
@RestController
@RequestMapping("/ops/simulator")
@RequiredArgsConstructor
public class OpsDeviceKeyController {

    private final LoadDeviceKeys loadDeviceKeys;
    private final ReplaceServerKeys replaceServerKeys;
    private final OpsDeviceApiMapper mapper;

    /** API-SIM-01 단말 키 파일 적재 */
    @PostMapping(path = "/device-keys", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<LoadDeviceKeysResponse> loadDeviceKeys(CurrentUser user, @RequestPart MultipartFile file)
            throws IOException {
        LoadDeviceKeysCommand command = LoadDeviceKeysCommand.builder()
                .operatorId(user.userId())
                .file(file.getBytes())
                .build();
        return ApiResponse.of(mapper.toResponse(loadDeviceKeys.execute(command)));
    }

    /** API-SIM-02 단말 공통 설정 입력 */
    @PutMapping("/server-keys")
    public ApiResponse<ReplaceServerKeysResponse> replaceServerKeys(
            CurrentUser user, @Valid @RequestBody ReplaceServerKeysRequest request) {
        return ApiResponse.of(
                mapper.toReplaceResponse(replaceServerKeys.execute(mapper.toCommand(user.userId(), request))));
    }
}
