package com.tomato.support;

import com.tomato.common.Settings;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * OpenAI Responses API with one forced tool call that returns this order's facts. The tool takes no arguments, so
 * the model cannot ask about anyone else's order. Any failure or ungrounded reply yields empty.
 */
@Component
@Order(2)
public class OpenAiAnswerWriter implements ProviderAnswerWriter {

    private static final Logger log = LoggerFactory.getLogger(OpenAiAnswerWriter.class);
    private static final String TOOL = "get_order_facts";
    private static final int MAX_OUTPUT_TOKENS = 1000;

    private static final Map<String, Object> TOOL_DEFINITION = Map.of(
            "type", "function",
            "name", TOOL,
            "description", "Returns the live status, timeline, ETA and delay reason of the customer's order",
            "parameters", Map.of("type", "object", "properties", Map.of(), "required", List.of(),
                    "additionalProperties", false),
            "strict", true);

    private final RestClient client;
    private final Settings settings;
    private final GroundingGuard guard;
    private final JsonMapper json;

    public OpenAiAnswerWriter(@Value("${tomato.support.openai.api-key}") String apiKey,
                              @Value("${tomato.support.openai.base-url}") String baseUrl,
                              @Value("${tomato.support.timeout-seconds}") long timeoutSeconds,
                              Settings settings, GroundingGuard guard, JsonMapper json) {
        Duration timeout = Duration.ofSeconds(timeoutSeconds);
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(timeout).build());
        factory.setReadTimeout(timeout);
        this.client = apiKey.isBlank() ? null : RestClient.builder()
                .requestFactory(factory)
                .baseUrl(baseUrl)
                .defaultHeader("Authorization", "Bearer " + apiKey)
                .build();
        this.settings = settings;
        this.guard = guard;
        this.json = json;
    }

    @Override
    public String provider() {
        return "openai";
    }

    @Override
    public boolean configured() {
        return client != null;
    }

    @Override
    public Optional<String> write(String question, OrderFacts.Facts facts) {
        if (client == null) {
            return Optional.empty();
        }
        try {
            return converse(question, facts).filter(a -> guard.isGrounded(a, facts.status()));
        } catch (RuntimeException e) {
            log.warn("Support model unavailable: {}", e.toString());
            return Optional.empty();
        }
    }

    private Optional<String> converse(String question, OrderFacts.Facts facts) {
        List<Object> input = new ArrayList<>();
        input.add(Map.of("role", "user", "content", question));

        JsonNode first = send(input, Map.of("type", "function", "name", TOOL));
        JsonNode call = null;
        for (JsonNode item : first.path("output")) {
            if ("function_call".equals(item.path("type").asString(""))) {
                call = item;
            }
        }
        if (call == null) {
            return Optional.empty(); // an answer given without looking is not trusted
        }
        String callId = call.path("call_id").asString("");
        input.add(Map.of("type", "function_call", "call_id", callId, "name", TOOL, "arguments", "{}"));
        input.add(Map.of("type", "function_call_output", "call_id", callId,
                "output", json.writeValueAsString(facts)));

        StringBuilder text = new StringBuilder();
        for (JsonNode item : send(input, "none").path("output")) {
            for (JsonNode part : item.path("content")) {
                if ("output_text".equals(part.path("type").asString(""))) {
                    text.append(part.path("text").asString(""));
                }
            }
        }
        return Optional.of(text.toString().trim()).filter(t -> !t.isEmpty());
    }

    /** Fails on anything but a completed response, so truncated text is never shown. */
    private JsonNode send(List<Object> input, Object toolChoice) {
        String body = json.writeValueAsString(Map.of(
                "model", settings.text("support.openai_model"),
                "instructions", settings.text("support.system_prompt"),
                "input", input,
                "tools", List.of(TOOL_DEFINITION),
                "tool_choice", toolChoice,
                "reasoning", Map.of("effort", "none"),
                "max_output_tokens", MAX_OUTPUT_TOKENS,
                "store", false));
        String response = client.post().uri("/responses")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(String.class);
        JsonNode result = json.readTree(response);
        String status = result.path("status").asString("");
        if (!"completed".equals(status)) {
            throw new IllegalStateException("Model response status: " + status);
        }
        return result;
    }
}
