package com.tomato.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.sun.net.httpserver.HttpServer;
import com.tomato.common.Settings;
import com.tomato.order.OrderStatus;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Talks to a local stand-in for the OpenAI API; no real calls are made. */
class OpenAiAnswerWriterTest {

    private static final String CALL = """
            {"status":"completed","output":[{"type":"function_call","call_id":"c1","name":"get_order_facts","arguments":"{}"}]}""";

    private final ArrayDeque<String> replies = new ArrayDeque<>();
    private final List<String> requests = new ArrayList<>();
    private final Settings settings = mock(Settings.class);
    private final OrderFacts.Facts facts = new OrderFacts.Facts(UUID.randomUUID(), OrderStatus.READY, true, false,
            600L, "NONE", false, "Your order is on schedule.", List.of());
    private HttpServer server;

    @BeforeEach
    void start() throws IOException {
        when(settings.text("support.openai_model")).thenReturn("test-model");
        when(settings.text("support.system_prompt")).thenReturn("prompt");
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/responses", exchange -> {
            requests.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String reply = replies.poll();
            byte[] body = (reply == null ? "{}" : reply).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(reply == null ? 500 : 200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private Optional<String> ask(String key) {
        return new OpenAiAnswerWriter(key, "http://localhost:" + server.getAddress().getPort(), 5, settings,
                new GroundingGuard(), JsonMapper.builder().build()).write("where is it?", facts);
    }

    private static String answer(String status, String text) {
        return """
                {"status":"%s","output":[{"type":"message","content":[{"type":"output_text","text":"%s"}]}]}"""
                .formatted(status, text);
    }

    @Test
    void answersFromTheToolResult() {
        replies.add(CALL);
        replies.add(answer("completed", "Your order is ready."));

        assertThat(ask("key")).contains("Your order is ready.");
        assertThat(requests).hasSize(2);
        assertThat(requests.get(1)).contains("function_call_output", "on schedule");
    }

    @Test
    void rejectsAClaimTheOrderHasNotReached() {
        replies.add(CALL);
        replies.add(answer("completed", "Your order has been delivered."));

        assertThat(ask("key")).isEmpty();
    }

    @Test
    void rejectsATruncatedReplyAnAnswerWithoutTheToolAndAServerError() {
        replies.add(CALL);
        replies.add(answer("incomplete", "Your order is"));
        assertThat(ask("key")).isEmpty();

        replies.add(answer("completed", "Your order is ready."));
        assertThat(ask("key")).isEmpty();

        assertThat(ask("key")).isEmpty();
    }

    @Test
    void makesNoCallWithoutAKey() {
        assertThat(ask("")).isEmpty();
        assertThat(requests).isEmpty();
    }
}
