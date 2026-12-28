package com.moduta.simulator.application.device;

import com.moduta.simulator.domain.device.PermitPurpose;

/** 서버 서명을 확인한 허가 토큰(Rent API 명세서 1.3). */
record PermitToken(PermitPurpose purpose, String requestId, int issueNo) {}
