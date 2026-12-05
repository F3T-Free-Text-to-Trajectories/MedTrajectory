package uk.ac.kcl.medtraj.extraction.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import uk.ac.kcl.medtraj.extraction.ExtractionProperties;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** At startup, in LLM and HYBRID modes, checks that the endpoint answers and serves the configured model. */
@Slf4j
@Component
public class LlmStartupCheck {

    private final ExtractionProperties props;
    private final RestClient.Builder builder;
    private final ObjectMapper mapper;

    public LlmStartupCheck(ExtractionProperties props, RestClient.Builder builder, ObjectMapper mapper) {
        this.props = props;
        this.builder = builder;
        this.mapper = mapper;
    }

    /**
     * Checks that the model endpoint answers and serves the configured model. Problems are warnings when the default
     * extraction type uses the model; otherwise only projects set to an LLM or hybrid type would be affected, so
     * they are logged for information.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void check() {
        boolean defaultUses = props.getMode() == ExtractionProperties.Mode.LLM || props.getMode() == ExtractionProperties.Mode.HYBRID;
        ExtractionProperties.Llm cfg = props.getLlm();
        String impact = defaultUses ? "Notes will fall back until it is." : "Projects set to an LLM or hybrid type will fall back until it is.";
        try {
            SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
            f.setConnectTimeout(Duration.ofSeconds(5));
            f.setReadTimeout(Duration.ofSeconds(15));
            RestClient.Builder b = builder.clone().baseUrl(cfg.getBaseUrl()).requestFactory(f);
            if (StringUtils.hasText(cfg.getApiKey())) b = b.defaultHeader("Authorization", "Bearer " + cfg.getApiKey());
            JsonNode res = mapper.readTree(b.build().get().uri("/models").retrieve().body(String.class));
            List<String> served = new ArrayList<>();
            res.path("data").forEach(m -> served.add(m.path("id").asText()));
            if (served.contains(cfg.getModel())) {
                log.info("LLM endpoint OK: {} is serving '{}'", cfg.getBaseUrl(), cfg.getModel());
            } else {
                warnOrInfo(defaultUses, "LLM endpoint {} answers but does not serve '{}' (LLM_MODEL). It serves: {}. " + impact,
                        cfg.getBaseUrl(), cfg.getModel(), served);
            }
        } catch (Exception e) {
            warnOrInfo(defaultUses, "LLM endpoint {} is not reachable from this container ({}). " + impact
                    + " Check LLM_BASE_URL (not localhost) and that the port is open to the Swarm nodes.", cfg.getBaseUrl(), e.getMessage());
        }
    }

    private static void warnOrInfo(boolean warn, String msg, Object... args) {
        if (warn) log.warn(msg, args);
        else log.info(msg, args);
    }
}
