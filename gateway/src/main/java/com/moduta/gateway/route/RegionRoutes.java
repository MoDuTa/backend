package com.moduta.gateway.route;

import com.moduta.common.core.deployment.ModutaProperties;
import com.moduta.gateway.route.GatewayRules.Region;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.*;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

/** F-GWY-01~03 지역 경로 설정. D-GWY-30에 따라 기동할 때 한 번만 읽는다. */
@Component
class RegionRoutes {
    private final Map<String, Region> regions;

    RegionRoutes(
            Environment environment,
            ModutaProperties deployment,
            GatewayRules rules,
            @Value("${moduta.gateway.regions-file:/etc/moduta/routes/routes.yaml}") Path file) {
        regions = environment.matchesProfiles("local") ? local(deployment, rules) : load(file);
    }

    @Nullable
    Region find(String tenant) {
        return regions.get(tenant);
    }

    private static Map<String, Region> local(ModutaProperties deployment, GatewayRules rules) {
        var result = new HashMap<String, Region>();
        String prefix = "rental.region-";
        if (deployment.local() != null) {
            for (String address : deployment.local().ports().keySet()) {
                if (address.startsWith(prefix)) result.put(address.substring(prefix.length()), Region.ACTIVE);
            }
        }
        if (rules.regions() != null) result.putAll(rules.regions());
        return Map.copyOf(result);
    }

    // Spring 설정으로 병합하면 숫자 키가 변환되거나 마운트 파일이 경로·권한 규칙을 덮어쓸 수 있다.
    private static Map<String, Region> load(Path file) {
        var options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        var yaml = new Yaml(new SafeConstructor(options));
        try (var input = Files.newInputStream(file)) {
            Object node = yaml.load(input);
            for (String key : List.of("moduta", "gateway", "regions")) {
                if (!(node instanceof Map<?, ?> map) || map.size() != 1 || !map.containsKey(key))
                    throw new IllegalArgumentException("moduta.gateway.regions만 설정해야 합니다");
                node = map.get(key);
            }
            if (!(node instanceof Map<?, ?> states) || states.isEmpty())
                throw new IllegalArgumentException("moduta.gateway.regions에 지자체가 없습니다");
            var result = new HashMap<String, Region>();
            states.forEach((key, value) -> {
                if (!(key instanceof String id) || !id.matches("[0-9]{3}") || id.equals("000"))
                    throw new IllegalArgumentException("지자체 번호는 001~999 문자열이어야 합니다");
                if (!(value instanceof String state)) throw new IllegalArgumentException(id + " 지역 상태가 잘못됐습니다");
                result.put(id, Region.valueOf(state));
            });
            return Map.copyOf(result);
        } catch (IOException | YAMLException | IllegalArgumentException ex) {
            throw new IllegalStateException("Gateway 지역 설정을 읽을 수 없습니다: " + file, ex);
        }
    }
}
