package com.tomato.support;

import com.tomato.common.Settings;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/**
 * Picks the provider named by support.provider; "auto" takes the first configured one, in bean order. Yields empty
 * on any problem, so the caller falls back to the rule based answer.
 */
@Component
@Primary
public class RoutingAnswerWriter implements AnswerWriter {

    private static final Logger log = LoggerFactory.getLogger(RoutingAnswerWriter.class);
    private static final String AUTO = "auto";

    private final List<ProviderAnswerWriter> providers;
    private final Settings settings;

    public RoutingAnswerWriter(List<ProviderAnswerWriter> providers, Settings settings) {
        this.providers = providers;
        this.settings = settings;
    }

    @Override
    public Optional<String> write(String question, OrderFacts.Facts facts) {
        try {
            String wanted = settings.text("support.provider").trim();
            return providers.stream()
                    .filter(p -> AUTO.equalsIgnoreCase(wanted) || p.provider().equalsIgnoreCase(wanted))
                    .filter(ProviderAnswerWriter::configured)
                    .findFirst()
                    .flatMap(p -> p.write(question, facts));
        } catch (RuntimeException e) {
            log.warn("Support provider unavailable: {}", e.toString());
            return Optional.empty();
        }
    }
}
