package com.moduta.fieldops.application.port;

import com.moduta.fieldops.domain.area.AreaTable;

/** F-FOP-01 한 번에 완성된 관할표만 제공한다. */
public interface AreaSource {
    AreaTable read();
}
