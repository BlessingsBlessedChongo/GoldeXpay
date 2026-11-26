package app.goldexpay.provider;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Signs and checks the confirmations sent by the mobile money network.
 *
 * <p>Both sides know one secret. The sender signs the facts of the message with
 * it (HMAC-SHA256); the receiver signs the same facts and compares. Anyone who
 * does not know the secret cannot forge a "payment successful" message.
 */
@Component
public class Signatures {

    private final byte[] secret;

    public Signatures(@Value("${goldexpay.webhook-secret}") String secret) {
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
    }

    public String sign(String eventId, String externalId, String status, long amount) {
        String facts = eventId + "." + externalId + "." + status + "." + amount;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(facts.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public boolean matches(String signature, String eventId, String externalId, String status, long amount) {
        if (signature == null) {
            return false;
        }
        byte[] expected = sign(eventId, externalId, status, amount).getBytes(StandardCharsets.UTF_8);
        // A constant-time comparison, so the time taken reveals nothing about the right answer.
        return MessageDigest.isEqual(expected, signature.getBytes(StandardCharsets.UTF_8));
    }
}
