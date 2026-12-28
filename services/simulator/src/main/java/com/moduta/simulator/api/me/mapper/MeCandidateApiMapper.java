package com.moduta.simulator.api.me.mapper;

import com.moduta.simulator.api.me.dto.CandidateResponse;
import com.moduta.simulator.api.me.dto.SendPermitResponse;
import com.moduta.simulator.api.me.dto.SendPermitTokenResponse;
import com.moduta.simulator.api.me.dto.SendSessionRequestRequest;
import com.moduta.simulator.api.me.dto.SendSessionRequestResponse;
import com.moduta.simulator.api.me.dto.SignedValueRequest;
import com.moduta.simulator.api.me.dto.SignedValueResponse;
import com.moduta.simulator.application.device.dto.CandidateResult;
import com.moduta.simulator.application.device.dto.HandleSessionRequestCommand;
import com.moduta.simulator.application.device.dto.HandleSessionRequestResult;
import com.moduta.simulator.application.device.dto.RespondToPermitTokenResult;
import com.moduta.simulator.application.device.dto.UnlockWithPermitResult;
import com.moduta.simulator.domain.device.SessionProof;
import com.moduta.simulator.domain.device.SignedValue;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-SIM-12~15의 요청과 응답. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface MeCandidateApiMapper {

    List<CandidateResponse> toResponse(List<CandidateResult> results);

    CandidateResponse toResponse(CandidateResult result);

    SendPermitTokenResponse toResponse(RespondToPermitTokenResult result);

    SendPermitResponse toResponse(UnlockWithPermitResult result);

    SendSessionRequestResponse toResponse(HandleSessionRequestResult result);

    HandleSessionRequestCommand toCommand(String candidateId, SendSessionRequestRequest request);

    default SignedValue toSignedValue(@Nullable SignedValueRequest request) {
        SignedValueRequest value = Objects.requireNonNull(request);
        return SignedValue.decode(
                Objects.requireNonNull(value.getSignedPayload()), Objects.requireNonNull(value.getSignature()));
    }

    default SessionProof toProof(String proof) {
        return SessionProof.decode(proof);
    }

    default SignedValueResponse toResponse(SignedValue value) {
        return SignedValueResponse.builder()
                .signedPayload(value.encodedPayload())
                .signature(value.encodedSignature())
                .build();
    }
}
