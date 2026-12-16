package com.stockmarket.portfolioservice;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.yaml.snakeyaml.Yaml;

/** docs/openapi.yaml es YAML válido, sus $ref resuelven y documenta exactamente las rutas de contrato expuestas. */
class OpenApiContractTest extends IntegrationTestSupport {

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mappings;

    @SuppressWarnings("unchecked")
    private static Map<String, Object> spec() throws Exception {
        try (Reader r = Files.newBufferedReader(Path.of("docs/openapi.yaml"), StandardCharsets.UTF_8)) {
            return new Yaml().load(r);
        }
    }

    @Test
    void allRefsResolve() throws Exception {
        Map<String, Object> spec = spec();
        List<String> refs = new ArrayList<>();
        collectRefs(spec, refs);
        assertThat(refs).isNotEmpty();
        for (String ref : refs) {
            Object node = spec;
            for (String part : ref.substring(2).split("/")) {
                node = node instanceof Map<?, ?> m ? m.get(part) : null;
            }
            assertThat(node).as("$ref " + ref).isNotNull();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void documentedOperationsMatchImplementedOnes() throws Exception {
        Set<String> documented = new TreeSet<>();
        ((Map<String, Map<String, Object>>) spec().get("paths")).forEach((path, ops) ->
                ops.keySet().stream().filter(k -> !"parameters".equals(k))
                        .forEach(method -> documented.add(method.toUpperCase() + " " + path)));

        Set<String> implemented = new TreeSet<>();
        mappings.getHandlerMethods().keySet().forEach(info -> info.getPatternValues().forEach(path ->
                info.getMethodsCondition().getMethods().forEach(m -> implemented.add(m.name() + " " + path))));
        // /dev/tokens solo existe con el perfil local y está fuera del contrato; /error es interno de Spring.
        implemented.removeIf(op -> op.endsWith(" /error") || op.endsWith(" /dev/tokens"));

        assertThat(documented).isEqualTo(implemented);
    }

    private static void collectRefs(Object node, List<String> refs) {
        if (node instanceof Map<?, ?> map) {
            map.forEach((k, v) -> {
                if ("$ref".equals(k)) {
                    refs.add((String) v);
                } else {
                    collectRefs(v, refs);
                }
            });
        } else if (node instanceof List<?> list) {
            list.forEach(v -> collectRefs(v, refs));
        }
    }
}
