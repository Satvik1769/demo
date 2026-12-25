package com.tomato.payment;

import com.tomato.common.ApiException;
import io.swagger.v3.oas.annotations.Operation;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@RestController
public class PaymentController {

    private static final String SUCCEEDED = "payment.succeeded";

    private final SignatureVerifier verifier;
    private final PaymentService payments;
    private final JsonMapper json;

    public PaymentController(SignatureVerifier verifier, PaymentService payments, JsonMapper json) {
        this.verifier = verifier;
        this.payments = payments;
        this.json = json;
    }

    /** The body is taken as raw bytes because the signature covers exactly what was sent. */
    @PostMapping("/api/payments/webhook")
    @Operation(summary = "Signed payment webhook")
    Map<String, String> webhook(@RequestHeader(value = "X-Signature", required = false) String signature,
                                @RequestBody byte[] rawBody) {
        verifier.verify(signature, rawBody);
        JsonNode event;
        try {
            event = json.readTree(rawBody);
        } catch (JacksonException e) {
            throw ApiException.badRequest("Body is not valid JSON");
        }
        String id = event.path("id").asString("");
        String type = event.path("type").asString("");
        if (id.isBlank() || type.isBlank()) {
            throw ApiException.badRequest("id and type are required");
        }
        if (!SUCCEEDED.equals(type)) {
            return Map.of("outcome", "IGNORED");
        }
        JsonNode data = event.path("data");
        if (!data.path("amount").isNumber()) {
            throw ApiException.badRequest("data.amount must be a number");
        }
        UUID orderId;
        try {
            orderId = UUID.fromString(data.path("order_id").asString(""));
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("data.order_id is invalid");
        }
        return Map.of("outcome", payments.succeeded(id, orderId, data.path("amount").decimalValue()));
    }
}
