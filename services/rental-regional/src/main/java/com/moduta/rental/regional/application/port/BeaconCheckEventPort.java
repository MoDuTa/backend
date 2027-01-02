package com.moduta.rental.regional.application.port;

import com.moduta.rental.regional.domain.beacon.BeaconSuspicion;
import java.time.OffsetDateTime;

/** EV-RNT-09 비콘 점검 필요 */
public interface BeaconCheckEventPort {

    void publish(BeaconSuspicion suspicion, OffsetDateTime now);
}
