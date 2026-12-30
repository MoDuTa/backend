package com.moduta.rental.central.application.history.dto;

import com.moduta.rental.central.domain.history.RideFeeRevision;
import com.moduta.rental.central.domain.history.RideHistory;
import com.moduta.rental.central.domain.history.RideReport;
import java.util.List;

/** 보존본의 대여·반납 내역 상세 */
public record GetPreservedRentalResult(RideHistory ride, List<RideFeeRevision> fees, List<RideReport> reports) {}
