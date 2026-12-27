package com.tomato.support;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.models.beta.AnthropicBeta;
import com.anthropic.models.beta.messages.BetaContentBlock;
import com.anthropic.models.beta.messages.BetaContentBlockParam;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.BetaToolResultBlockParam;
import com.anthropic.models.beta.messages.BetaToolUseBlock;
import com.anthropic.models.beta.messages.MessageCreateParams;
import com.fasterxml.jackson.annotation.JsonClassDescription;
import com.tomato.common.Settings;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Claude answers through a tool that returns this order's facts. The tool takes no arguments, so the model cannot
 * ask about anyone else's order. Any failure, refusal or ungrounded reply yields empty.
 */
@Component
@Order(1)
public class ClaudeAnswerWriter implements ProviderAnswerWriter {

    private static final Logger log = LoggerFactory.getLogger(ClaudeAnswerWriter.class);
    private static final int MAX_TURNS = 3;
    private static final long MAX_TOKENS = 4000;

    @JsonClassDescription("Returns the live status, timeline, ETA and delay reason of the customer's order")
    static class GetOrderFacts {
    }

    private final AnthropicClient client;
    private final String model;
    private final Settings settings;
    private final GroundingGuard guard;
    private final JsonMapper json;

    public ClaudeAnswerWriter(@Value("${tomato.support.api-key}") String apiKey,
                              @Value("${tomato.support.model}") String model,
                              @Value("${tomato.support.timeout-seconds}") long timeoutSeconds,
                              Settings settings, GroundingGuard guard, JsonMapper json) {
        this.client = apiKey.isBlank() ? null : AnthropicOkHttpClient.builder()
                .apiKey(apiKey).timeout(Duration.ofSeconds(timeoutSeconds)).maxRetries(1).build();
        this.model = model;
        this.settings = settings;
        this.guard = guard;
        this.json = json;
    }

    @Override
    public String provider() {
        return "claude";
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
        MessageCreateParams.Builder request = MessageCreateParams.builder()
                .model(model)
                .maxTokens(MAX_TOKENS)
                .system(settings.text("support.system_prompt"))
                .outputConfig(BetaOutputConfig.builder().effort(BetaOutputConfig.Effort.LOW).build())
                .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
                .fallbacksDefault()
                .addTool(GetOrderFacts.class)
                .addUserMessage(question);
        boolean consulted = false;
        for (int turn = 0; turn < MAX_TURNS; turn++) {
            BetaMessage response = client.beta().messages().create(request.build());
            StopReasonCheck stop = StopReasonCheck.of(response);
            if (stop == StopReasonCheck.TOOL_USE) {
                List<BetaContentBlockParam> results = new ArrayList<>();
                for (BetaContentBlock block : response.content()) {
                    block.toolUse().ifPresent(use -> results.add(result(use, facts)));
                }
                request.addMessage(response).addUserMessageOfContentBlockParams(results);
                consulted = true;
            } else if (stop == StopReasonCheck.DONE && consulted) {
                String text = response.content().stream()
                        .flatMap(b -> b.text().stream())
                        .map(t -> t.text())
                        .collect(Collectors.joining())
                        .trim();
                return text.isEmpty() ? Optional.empty() : Optional.of(text);
            } else {
                return Optional.empty(); // refusal, truncation, or an answer given without looking
            }
        }
        return Optional.empty();
    }

    private BetaContentBlockParam result(BetaToolUseBlock use, OrderFacts.Facts facts) {
        return BetaContentBlockParam.ofToolResult(BetaToolResultBlockParam.builder()
                .toolUseId(use.id())
                .content(json.writeValueAsString(facts))
                .build());
    }

    private enum StopReasonCheck {
        TOOL_USE, DONE, OTHER;

        static StopReasonCheck of(BetaMessage message) {
            BetaStopReason reason = message.stopReason().orElse(null);
            if (BetaStopReason.TOOL_USE.equals(reason)) {
                return TOOL_USE;
            }
            return BetaStopReason.END_TURN.equals(reason) ? DONE : OTHER;
        }
    }
}
