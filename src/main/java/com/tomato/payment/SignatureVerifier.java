package com.tomato.payment;

import com.tomato.common.ApiException;
import com.tomato.common.Settings;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Verifies "t=<unix seconds>,v1=<hex HMAC-SHA256(secret, t.rawBody)>". */
@Component
public class SignatureVerifier {

    private static final String ALGORITHM = "HmacSHA256";

    private final String secret;
    private final Settings settings;

    public SignatureVerifier(@Value("${tomato.payment.webhook-secret}") String secret, Settings settings) {
        this.secret = secret;
        this.settings = settings;
    }

    public void verify(String header, byte[] rawBody) {
        if (secret.isBlank()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "WEBHOOK_NOT_CONFIGURED",
                    "Webhook secret is not configured");
        }
        Map<String, String> parts = new HashMap<>();
        for (String part : header == null ? new String[0] : header.split(",")) {
            String[] pair = part.trim().split("=", 2);
            if (pair.length == 2) {
                parts.put(pair[0], pair[1]);
            }
        }
        String timestamp = parts.get("t");
        String signature = parts.get("v1");
        if (timestamp == null || signature == null || !timestamp.matches("\\d{1,12}")) {
            throw rejected("Missing or malformed signature");
        }
        if (!MessageDigest.isEqual(sign(timestamp, rawBody).getBytes(StandardCharsets.US_ASCII),
                signature.getBytes(StandardCharsets.US_ASCII))) {
            throw rejected("Signature does not match");
        }
        long age = Math.abs(Instant.now().getEpochSecond() - Long.parseLong(timestamp));
        if (age > settings.number("payment.signature_tolerance_seconds")) {
            throw rejected("Signature timestamp is outside the allowed window");
        }
    }

    String sign(String timestamp, byte[] rawBody) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), ALGORITHM));
            mac.update((timestamp + ".").getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(mac.doFinal(rawBody));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static ApiException rejected(String reason) {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_SIGNATURE", reason);
    }
}
