package com.moduta.rental.regional.application.device;

import com.moduta.rental.regional.application.device.dto.EvidenceKind;
import com.moduta.rental.regional.domain.device.SignedValue;

/**
 * 앱이 전달한 증거 하나.
 *
 * @param clientRef 결과와 짝짓는 값
 */
record AppEvidence(String clientRef, EvidenceKind kind, SignedValue value) {}
