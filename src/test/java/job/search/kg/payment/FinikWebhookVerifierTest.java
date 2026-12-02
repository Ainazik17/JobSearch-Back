package job.search.kg.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class FinikWebhookVerifierTest {

    @Test
    void acceptsValidSignatureAndRejectsTamperedBody() throws Exception {
        KeyPair kp = KeyPairGenerator.getInstance("RSA").generateKeyPair();
        Path pem = Files.createTempFile("finik", ".pem");
        Files.writeString(pem, "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder().encodeToString(kp.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----\n");

        FinikWebhookVerifier v = new FinikWebhookVerifier(new ObjectMapper(), new DefaultResourceLoader());
        ReflectionTestUtils.setField(v, "publicKeyPath", "file:" + pem);
        ReflectionTestUtils.setField(v, "enforce", true);

        String body = "{\"status\":\"SUCCEEDED\",\"amount\":990,\"fields\":{\"PaymentId\":\"p1\"},\"accountId\":\"a\"}";
        Map<String, String> headers = new HashMap<>();
        headers.put("host", "workkg.com");
        headers.put("x-api-timestamp", "1700000000000");
        headers.put("content-type", "application/json");

        // Каноническая строка: ключи тела по алфавиту, host первым
        String canonical = "post\n/api/webhooks/finik/payment\nhost:workkg.com&x-api-timestamp:1700000000000\n"
                + "{\"accountId\":\"a\",\"amount\":990,\"fields\":{\"PaymentId\":\"p1\"},\"status\":\"SUCCEEDED\"}";
        assertEquals(canonical, v.canonical("POST", "/api/webhooks/finik/payment", headers, body));

        Signature s = Signature.getInstance("SHA256withRSA");
        s.initSign(kp.getPrivate());
        s.update(canonical.getBytes(StandardCharsets.UTF_8));
        headers.put("signature", Base64.getEncoder().encodeToString(s.sign()));

        assertTrue(v.isTrusted("post", "/api/webhooks/finik/payment", headers, body));
        assertFalse(v.isTrusted("post", "/api/webhooks/finik/payment", headers, body.replace("990", "1")));

        headers.remove("signature");
        assertFalse(v.isTrusted("post", "/api/webhooks/finik/payment", headers, body));
        ReflectionTestUtils.setField(v, "enforce", false);
        assertTrue(v.isTrusted("post", "/api/webhooks/finik/payment", headers, body)); // режим лога
    }
}
