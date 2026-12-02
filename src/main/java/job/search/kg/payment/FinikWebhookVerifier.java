package job.search.kg.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Проверка подписи webhook эквайринга Finik (RSA-SHA256 публичным ключом Finik).
 * Каноническая строка — как при подписи наших запросов: метод, путь, host + x-api-* заголовки,
 * тело JSON с ключами по алфавиту.
 *
 * finik.webhook.enforce-signature=false (по умолчанию): результат только пишется в лог ([finik-sig]),
 * чтобы сначала убедиться на проде, что настоящие webhook проходят проверку. После этого включить true —
 * тогда без верной подписи платёж не подтверждается.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class FinikWebhookVerifier {

    private final ObjectMapper objectMapper;
    private final ResourceLoader resourceLoader;

    @Value("${finik.public-key-path:classpath:finik-public-key.pem}")
    private String publicKeyPath;

    @Value("${finik.webhook.enforce-signature:false}")
    private boolean enforce;

    private volatile PublicKey publicKey;

    /** @return можно ли доверять уведомлению (в режиме лога — всегда true, но пишет результат) */
    public boolean isTrusted(String method, String path, Map<String, String> headers, String rawBody) {
        boolean valid = verify(method, path, headers, rawBody);
        if (valid) {
            log.info("[finik-sig] valid signature for {}", path);
            return true;
        }
        if (!enforce) {
            log.warn("[finik-sig] INVALID or missing signature for {} — accepted because enforce-signature=false", path);
            return true;
        }
        log.error("[finik-sig] rejected webhook with invalid signature for {}", path);
        return false;
    }

    boolean verify(String method, String path, Map<String, String> headers, String rawBody) {
        String signature = header(headers, "signature");
        if (signature == null || signature.isBlank()) return false;
        try {
            String canonical = canonical(method, path, headers, rawBody);
            Signature verifier = Signature.getInstance("SHA256withRSA");
            verifier.initVerify(key());
            verifier.update(canonical.getBytes(StandardCharsets.UTF_8));
            return verifier.verify(Base64.getDecoder().decode(signature.trim()));
        } catch (Exception e) {
            log.warn("[finik-sig] verification error: {}", e.getMessage());
            return false;
        }
    }

    String canonical(String method, String path, Map<String, String> headers, String rawBody) throws Exception {
        TreeMap<String, String> signed = new TreeMap<>();
        headers.forEach((k, v) -> {
            String key = k.toLowerCase();
            if (key.equals("host") || key.startsWith("x-api-")) signed.put(key, v);
        });
        List<String> parts = new ArrayList<>();
        if (signed.containsKey("host")) parts.add("host:" + signed.remove("host"));
        signed.forEach((k, v) -> parts.add(k + ":" + v));

        ObjectMapper sorted = objectMapper.copy().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
        String body = rawBody == null || rawBody.isBlank() ? "" : sorted.writeValueAsString(objectMapper.readValue(rawBody, Object.class));

        return method.toLowerCase() + "\n" + path + "\n" + String.join("&", parts) + "\n" + body;
    }

    private PublicKey key() throws Exception {
        if (publicKey == null) {
            try (InputStream in = resourceLoader.getResource(publicKeyPath).getInputStream()) {
                String pem = new String(in.readAllBytes(), StandardCharsets.UTF_8)
                        .replace("-----BEGIN PUBLIC KEY-----", "")
                        .replace("-----END PUBLIC KEY-----", "")
                        .replaceAll("\\s", "");
                publicKey = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(pem)));
            }
        }
        return publicKey;
    }

    private static String header(Map<String, String> headers, String name) {
        return headers.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(name))
                .map(Map.Entry::getValue).findFirst().orElse(null);
    }
}
