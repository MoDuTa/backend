package com.moduta.rental.regional.application.permit;

import com.moduta.rental.regional.domain.permit.PermitPurpose;
import com.moduta.rental.regional.domain.permit.ServerSigner;
import com.moduta.rental.regional.domain.permit.SignedText;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** 허가 토큰과 허가값을 만들어 서버 서명 키로 서명한다(API 명세서 1.3). 시각과 이용자는 담지 않는다. */
@Component
@RequiredArgsConstructor
public class PermitWriter {

    private static final int FORMAT_VERSION = 1;

    private final ServerSigner signer;
    private final JsonMapper json;

    /** 서명에 쓰는 서버 키 ID */
    public String serverKeyId() {
        return signer.keyId();
    }

    /**
     * 허가 토큰.
     *
     * @param issueNo 같은 요청 안의 발급 번호
     */
    public SignedText writeToken(PermitPurpose purpose, String bikeNo, String requestId, int issueNo) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("formatVersion", FORMAT_VERSION);
        body.put("purpose", purpose.name());
        body.put("bikeNo", bikeNo);
        body.put("requestId", requestId);
        body.put("issueNo", issueNo);
        body.put("serverKeyId", signer.keyId());
        return signer.sign(json.writeValueAsBytes(body));
    }

    public SignedText writePermit(PermitContent permit) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("purpose", permit.purpose().name());
        body.put("bikeNo", permit.bikeNo());
        body.put("rentalId", permit.rentalId());
        body.put("requestId", permit.requestId());
        body.put("deviceNonce", permit.deviceNonce());
        body.put("sessionKeyEnc", permit.sessionKeyEnc());
        body.put("sessionValidSeconds", permit.sessionValidSeconds());
        body.put("ackSeq", permit.ackSeq());
        body.put("serverKeyId", signer.keyId());
        return signer.sign(json.writeValueAsBytes(body));
    }
}
