package com.moduta.rental.central.application.history.dto;

import com.moduta.rental.central.domain.history.RideHistory;
import com.moduta.rental.central.domain.history.RideReport;
import java.util.List;

/** 보존본의 이용 내역 상세 */
public record GetMyRideResult(RideHistory ride, List<RideReport> reports) {}
