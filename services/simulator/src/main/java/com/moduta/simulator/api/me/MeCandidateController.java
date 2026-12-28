package com.moduta.simulator.api.me;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.simulator.api.me.dto.CandidateResponse;
import com.moduta.simulator.api.me.dto.SendPermitRequest;
import com.moduta.simulator.api.me.dto.SendPermitResponse;
import com.moduta.simulator.api.me.dto.SendPermitTokenRequest;
import com.moduta.simulator.api.me.dto.SendPermitTokenResponse;
import com.moduta.simulator.api.me.dto.SendSessionRequestRequest;
import com.moduta.simulator.api.me.dto.SendSessionRequestResponse;
import com.moduta.simulator.api.me.mapper.MeCandidateApiMapper;
import com.moduta.simulator.application.device.FindCandidates;
import com.moduta.simulator.application.device.HandleSessionRequest;
import com.moduta.simulator.application.device.RespondToPermitToken;
import com.moduta.simulator.application.device.UnlockWithPermit;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * F-SIM-06~09 앱과 가상 단말의 통신. 앱의 BLE 통신을 대신한다. 역할은 Gateway가 확인한다.
 *
 * <p>누가 부르는지로 대여 자격을 가르지 않는다. 실물 단말처럼 서버 서명과 세션 키만 믿는다(R-SIM-01).
 */
@RestController
@RequestMapping("/me/simulator/candidates")
@RequiredArgsConstructor
public class MeCandidateController {

    private static final int MAX_CANDIDATE_ID = 64;

    private final FindCandidates findCandidates;
    private final RespondToPermitToken respondToPermitToken;
    private final UnlockWithPermit unlockWithPermit;
    private final HandleSessionRequest handleSessionRequest;
    private final MeCandidateApiMapper mapper;

    /** API-SIM-12 근처 단말 찾기 */
    @GetMapping
    public ApiResponse<List<CandidateResponse>> listCandidates(
            @RequestParam @Pattern(regexp = "[0-9]{3}-[0-9]{6}") String bikeNo) {
        return ApiResponse.of(mapper.toResponse(findCandidates.execute(bikeNo)));
    }

    /** API-SIM-13 허가 토큰 전달 */
    @PostMapping("/{candidateId}/permit-tokens")
    public ApiResponse<SendPermitTokenResponse> sendPermitToken(
            @PathVariable @Size(max = MAX_CANDIDATE_ID) String candidateId,
            @Valid @RequestBody SendPermitTokenRequest request) {
        return ApiResponse.of(mapper.toResponse(
                respondToPermitToken.execute(candidateId, mapper.toSignedValue(request.getPermitToken()))));
    }

    /** API-SIM-14 허가값 전달 */
    @PostMapping("/{candidateId}/permits")
    public ApiResponse<SendPermitResponse> sendPermit(
            @PathVariable @Size(max = MAX_CANDIDATE_ID) String candidateId,
            @Valid @RequestBody SendPermitRequest request) {
        return ApiResponse.of(
                mapper.toResponse(unlockWithPermit.execute(candidateId, mapper.toSignedValue(request.getPermit()))));
    }

    /** API-SIM-15 세션 키 요청 */
    @PostMapping("/{candidateId}/session-requests")
    public ApiResponse<SendSessionRequestResponse> sendSessionRequest(
            @PathVariable @Size(max = MAX_CANDIDATE_ID) String candidateId,
            @Valid @RequestBody SendSessionRequestRequest request) {
        return ApiResponse.of(mapper.toResponse(handleSessionRequest.execute(mapper.toCommand(candidateId, request))));
    }
}
