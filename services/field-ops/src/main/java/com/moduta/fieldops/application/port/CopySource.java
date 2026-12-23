package com.moduta.fieldops.application.port;

import com.moduta.fieldops.domain.copy.CopyTarget;
import java.util.List;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** F-FOP-11 각 서비스의 원본 버전과 필요한 상세값만 요청한다. */
public interface CopySource {
    record Versions(JsonNode rows, @Nullable String next) {}

    Versions versions(CopyTarget target, @Nullable String cursor);

    List<JsonNode> details(CopyTarget target, List<String> ids);
}
