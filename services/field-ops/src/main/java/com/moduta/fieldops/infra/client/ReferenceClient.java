package com.moduta.fieldops.infra.client;

import com.moduta.fieldops.application.port.CopySource;
import com.moduta.fieldops.domain.copy.CopyTarget;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** F-FOP-11 STN-15·16, BIK-18·19, ACC-59·60 원본 대조. */
@Component
@RequiredArgsConstructor
public class ReferenceClient implements CopySource {
    private final StationHttpClient station;
    private final BikeHttpClient bike;
    private final AccountHttpClient account;

    @Override
    public Versions versions(CopyTarget target, @Nullable String cursor) {
        var result = switch (target) {
            case CENTER -> bike.versions();
            case DRIVER -> account.versions(cursor, 1000);
            case STATION -> station.versions(cursor);
        };
        var page = SourcePage.read(result, new HashSet<>());
        if (target == CopyTarget.CENTER && page.next() != null) throw new IllegalArgumentException("센터 목록 누락");
        return new Versions(page.data(), page.next());
    }

    @Override
    public List<JsonNode> details(CopyTarget target, List<String> ids) {
        if (target == CopyTarget.DRIVER)
            return List.of(account.driver(ids.getFirst()).path("data"));
        var result = target == CopyTarget.STATION
                ? station.snapshots(new StationHttpClient.Snapshots(ids))
                : bike.snapshots(ids);
        var page = SourcePage.read(result, new HashSet<>());
        if (page.next() != null) throw new IllegalArgumentException("상세 응답 누락");
        var rows = new ArrayList<JsonNode>();
        page.data().forEach(rows::add);
        return List.copyOf(rows);
    }
}
