package com.moduta.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.gateway.error.GatewayFailure;
import com.moduta.gateway.route.GatewayRules;
import com.moduta.gateway.route.GatewayRules.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.*;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

class GatewayContractTest {
    private static final Pattern ROLE = Pattern.compile("`([A-Z_]+)`");
    private static final Map<String, Scope> SCOPES = Map.of(
            "없음",
            Scope.CENTRAL,
            "헤더",
            Scope.REGION,
            "헤더 = 소속",
            Scope.OWN,
            "헤더 + 경로 번호",
            Scope.PREFIX,
            "헤더(이전 번호 포함)",
            Scope.HISTORY,
            "헤더(이전 번호 포함) = 소속",
            Scope.OWN_HISTORY,
            "경로(자전거 식별번호 앞 3자리)",
            Scope.DEVICE);

    @Test
    @DisplayName("F-GWY-01 로그인이 필요한 요청 처리 · F-GWY-02 공개 요청 처리 · F-GWY-03 단말 메시지 보내기 명세와 모든 경로·권한을 대조한다")
    void contract() throws IOException {
        var env = new StandardEnvironment();
        new YamlPropertySourceLoader()
                .load("routes", new ClassPathResource("routes.yaml"))
                .forEach(env.getPropertySources()::addFirst);
        var config = Binder.get(env).bind("moduta.gateway", GatewayRules.class).get();
        var routes = config.compile();
        var rules = config.rules().stream().collect(Collectors.toMap(Rule::id, r -> r));
        var documented = new HashSet<String>();
        var used = new HashSet<String>();
        var spec = new ClassPathResource("Gateway_API명세서.md").getContentAsString(StandardCharsets.UTF_8);
        for (String line : spec.lines().toList()) {
            if (line.startsWith("| <a id=\"rt-gwy-")) {
                var cells = line.split("\\|", -1);
                String id = cells[1].strip().split("</a>", -1)[1];
                assertThat(documented.add(id)).as(id).isTrue();
                assertThat(rules).containsKey(id);
                verifyRule(rules.get(id), cells);
            }
            if (line.startsWith("| [API-") && line.contains("| [RT-GWY-")) {
                var fields = line.split("\\|", -1);
                String method = fields[2].strip();
                String path =
                        fields[3].replace("`", "").strip().split("\\?", -1)[0].replaceAll("\\{[^}]+\\}", "001-abc");
                String expected = fields[4].strip().split("]", -1)[0].substring(1);
                String actual =
                        GatewayRules.match(routes, method, "/api" + path).id();
                assertThat(actual).as("%s %s", method, path).isEqualTo(expected);
                used.add(actual);
            }
        }
        assertThat(documented).isNotEmpty().isEqualTo(rules.keySet()).isEqualTo(used);
        assertThat(rules.get("RT-GWY-07").timeoutSeconds())
                .as("F-GWY-03 단말 메시지 응답 대기(초)")
                .isEqualTo(10);
    }

    @Test
    @DisplayName("F-GWY-01·02·03 Gateway 오류 안내를 API 명세서 6장의 코드별 문구와 대조한다")
    void errorMessages() throws IOException {
        var spec = new ClassPathResource("Gateway_API명세서.md").getContentAsString(StandardCharsets.UTF_8);
        var errors = spec.lines().filter(line -> line.startsWith("| GWY_")).toList();
        assertThat(errors).isNotEmpty();
        for (var line : errors) {
            var cells = line.split("\\|", -1);
            var code = cells[1].strip();
            var failure = new GatewayFailure(Integer.parseInt(cells[2].strip()), code.substring(4));
            if (code.equals("GWY_TOKEN_EXPIRED")) continue; // 앱에서 자동 재발급하며 화면에 표시하지 않는다.
            assertThat(failure.clientMessage()).as(code).isEqualTo(cells[3].strip());
        }
    }

    private static void verifyRule(Rule rule, String[] cells) {
        var auth = cells[5].strip();
        var roles = ROLE.matcher(cells[6]).results().map(m -> m.group(1)).collect(Collectors.toSet());
        var actual = new HashSet<String>();
        if (rule.roles() != null) rule.roles().forEach(role -> actual.add(role.name()));
        assertThat(actual).as(rule.id()).isEqualTo(roles);
        assertThat(rule.scope()).as(rule.id()).isEqualTo(SCOPES.get(cells[4].strip()));
        assertThat(cells[3].strip().replace("rental-history(중앙)", "rental(중앙)"))
                .as(rule.id())
                .startsWith(rule.service() + "(");
        assertThat(rule.withdrawing()).as(rule.id()).isEqualTo(auth.contains("탈퇴"));
        assertThat(rule.stopping()).as(rule.id()).isEqualTo(auth.contains("중지"));
        assertThat(rule.passwordChange()).as(rule.id()).isEqualTo(auth.contains("최초"));
        assertThat(rule.access())
                .as(rule.id())
                .isEqualTo(auth.contains("일반") ? Access.SESSION : auth.contains("공개") ? Access.PUBLIC : Access.DEVICE);
    }
}
