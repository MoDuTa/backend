package com.moduta.station.application.stock;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.station.domain.station.StationIds;
import com.moduta.station.domain.station.StationStockRepository;
import java.time.OffsetDateTime;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.messaging.converter.MessageConversionException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** F-STN-06 재고 변경 반영 */
@Service
@RequiredArgsConstructor
public class ReceiveStock {
    private final StationStockRepository repository;
    private final JsonMapper json;
    private final DeploymentNames names;

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public void execute(String raw) {
        var e = json.readTree(raw);
        var p = e.path("payload");
        String id = e.path("eventId").asString("");
        String tenant = names.tenantId().orElseThrow().value();
        String site = p.path("stationId").asString("");
        var seq = p.path("stockSeq");
        var count = p.path("availableCount");
        if (!StationIds.isRequestKey(id)
                || !"EV-RNT-05".equals(e.path("eventType").asString(""))
                || !e.path("schemaVersion").isIntegralNumber()
                || !"1".equals(e.path("schemaVersion").asString())
                || !tenant.equals(e.path("tenantId").asString(""))
                || !StationIds.isLocal(site, tenant)
                || !seq.isIntegralNumber()
                || !seq.canConvertToLong()
                || seq.asLong() < 1
                || seq.asLong() > 9007199254740991L
                || !count.isIntegralNumber()
                || !count.canConvertToInt()
                || count.asInt() < 0
                || !p.path("isResend").isBoolean()) throw new MessageConversionException("EV-RNT-05 형식 또는 관할 오류");
        OffsetDateTime changed;
        try {
            changed = OffsetDateTime.parse(p.path("changedAt").asString(""));
        } catch (java.time.DateTimeException ex) {
            throw new MessageConversionException("재고 변경 시각 오류", ex);
        }
        long v = seq.asLong();
        int n = count.asInt();
        boolean resend = p.path("isResend").asBoolean();
        var row = repository.lockStock(site, (r, i) -> new Stock(r.getLong(1), r.getInt(2), r.getBoolean(3)));
        var old = row.orElse(new Stock(0, 0, false));
        if (v < old.version() || (v == old.version() && !resend && (old.count() == n || old.confirmed()))) {
            repository.supersede(UUID.fromString(id));
            return;
        }
        if (row.isEmpty() || (v == old.version() && !resend)) {
            repository.deferStock(
                    UUID.fromString(id),
                    tenant,
                    site,
                    v,
                    raw,
                    row.isEmpty(),
                    old.count(),
                    row.isEmpty() ? "MISSING" : "CONFLICT");
            if (row.isPresent()) repository.markConflict(v, site);
            return;
        }
        if (v == old.version() && n == old.count()) {
            repository.confirm(v, site);
        } else repository.apply(v, n, resend, changed, site);
        repository.resolve(UUID.fromString(id), site, v);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public void defer(String raw, boolean terminal) {
        var e = json.readTree(raw);
        var p = e.path("payload");
        String id = e.path("eventId").asString("");
        String site = p.path("stationId").asString("");
        String region = e.path("tenantId").asString("");
        var seq = p.path("stockSeq");
        if (!StationIds.isRequestKey(id)) throw new MessageConversionException("재고 이벤트 번호 누락");
        long v = seq.isIntegralNumber() && seq.canConvertToLong() ? seq.asLong() : 0;
        if (v < 1 || v > 9007199254740991L) v = 0;
        if (region.equals(names.tenantId().orElseThrow().value()) && StationIds.isLocal(site, region) && v > 0) {
            repository.requireRevision(v, site);
        }
        repository.deferFailure(
                UUID.fromString(id),
                region.isBlank() || region.length() > 10 ? "" : region,
                site.isBlank() || site.length() > 40 ? "" : site,
                v,
                raw,
                terminal ? "INVALID" : "WRITE_FAILED",
                terminal ? "UNPROCESSABLE" : "PENDING",
                terminal);
    }

    private record Stock(long version, int count, boolean confirmed) {}
}
