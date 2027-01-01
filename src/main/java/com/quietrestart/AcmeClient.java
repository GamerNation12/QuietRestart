package com.quietrestart;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.math.BigInteger;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.time.Duration;
import java.util.Base64;

/** Asks Let's Encrypt for a certificate (ACME, RFC 8555), proving the name with a DNS record. */
final class AcmeClient {
    static final String LETS_ENCRYPT = System.getProperty("quietrestart.acme", "https://acme-v02.api.letsencrypt.org/directory");
    private static final int TRIES = 40;

    /** Puts the text in the name's _acme-challenge TXT record, and returns once it can be seen. */
    interface Record {
        void publish(String text) throws IOException, InterruptedException;
    }

    /** Says what went wrong in words for the operator. */
    static final class Refused extends IOException {
        Refused(String message) {
            super(message);
        }
    }

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
    private final KeyPair account;
    private JsonObject directory;
    private String nonce, accountUrl;

    AcmeClient(KeyPair account) {
        this.account = account;
    }

    /** Returns the certificate chain as PEM. The operator agreed to the terms on the setup page. */
    String order(String name, KeyPair key, Record record) throws IOException, InterruptedException, GeneralSecurityException {
        directory = json(http.send(get(LETS_ENCRYPT), HttpResponse.BodyHandlers.ofString()));
        JsonObject hello = new JsonObject();
        hello.addProperty("termsOfServiceAgreed", true);
        accountUrl = location(post(directory.get("newAccount").getAsString(), hello));

        JsonObject wanted = new JsonObject(), id = new JsonObject();
        id.addProperty("type", "dns");
        id.addProperty("value", name);
        JsonArray ids = new JsonArray();
        ids.add(id);
        wanted.add("identifiers", ids);
        HttpResponse<String> placed = post(directory.get("newOrder").getAsString(), wanted);
        String orderUrl = location(placed);
        JsonObject order = json(placed);
        for (JsonElement url : order.getAsJsonArray("authorizations")) prove(url.getAsString(), record);

        JsonObject request = new JsonObject();
        request.addProperty("csr", base64(Der.request(key, name)));
        order = json(post(order.get("finalize").getAsString(), request));
        for (int i = 0; !status(order).equals("valid"); i++) {
            if (status(order).equals("invalid") || i == TRIES) throw new Refused("Let's Encrypt didn't give a certificate. Try again in an hour.");
            Thread.sleep(2000);
            order = json(post(orderUrl, null));
        }
        return post(order.get("certificate").getAsString(), null).body();
    }

    private void prove(String url, Record record) throws IOException, InterruptedException, GeneralSecurityException {
        JsonObject state = json(post(url, null));
        if (status(state).equals("valid")) return; // proven not long ago
        JsonObject dns = null;
        for (JsonElement c : state.getAsJsonArray("challenges")) {
            if (c.getAsJsonObject().get("type").getAsString().equals("dns-01")) dns = c.getAsJsonObject();
        }
        if (dns == null) throw new Refused("Let's Encrypt doesn't offer the DNS check for this name.");
        record.publish(answer(dns.get("token").getAsString()));
        post(dns.get("url").getAsString(), new JsonObject());
        for (int i = 0; i < TRIES; i++) {
            Thread.sleep(2000);
            state = json(post(url, null));
            if (status(state).equals("valid")) return;
            if (!status(state).equals("pending")) break;
        }
        throw new Refused("Let's Encrypt couldn't check the name. Try again in a few minutes.");
    }

    private String answer(String token) throws GeneralSecurityException {
        String print = base64(sha256(jwk().toString()));
        return base64(sha256(token + "." + print));
    }

    /** In this order and without spaces, because the thumbprint is made from it. */
    private JsonObject jwk() {
        ECPublicKey key = (ECPublicKey) account.getPublic();
        JsonObject o = new JsonObject();
        o.addProperty("crv", "P-256");
        o.addProperty("kty", "EC");
        o.addProperty("x", base64(bytes32(key.getW().getAffineX())));
        o.addProperty("y", base64(bytes32(key.getW().getAffineY())));
        return o;
    }

    /** A null payload only reads what is there. */
    private HttpResponse<String> post(String url, JsonObject payload) throws IOException, InterruptedException, GeneralSecurityException {
        for (int i = 0; ; i++) {
            if (nonce == null) {
                nonce = http.send(HttpRequest.newBuilder(URI.create(directory.get("newNonce").getAsString())).timeout(Duration.ofSeconds(20))
                        .method("HEAD", HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.discarding())
                        .headers().firstValue("Replay-Nonce").orElseThrow(() -> new IOException("no nonce"));
            }
            HttpResponse<String> res = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30))
                    .header("Content-Type", "application/jose+json")
                    .POST(HttpRequest.BodyPublishers.ofString(sign(url, payload))).build(), HttpResponse.BodyHandlers.ofString());
            nonce = res.headers().firstValue("Replay-Nonce").orElse(null);
            if (res.statusCode() < 300) return res;
            if (i < 3 && res.body().contains("urn:ietf:params:acme:error:badNonce")) continue;
            throw refusal(res);
        }
    }

    String sign(String url, JsonObject payload) throws GeneralSecurityException {
        JsonObject head = new JsonObject();
        head.addProperty("alg", "ES256");
        if (accountUrl == null) head.add("jwk", jwk());
        else head.addProperty("kid", accountUrl);
        head.addProperty("nonce", nonce);
        head.addProperty("url", url);
        String top = base64(head.toString().getBytes(StandardCharsets.UTF_8));
        String body = payload == null ? "" : base64(payload.toString().getBytes(StandardCharsets.UTF_8));
        Signature s = Signature.getInstance("SHA256withECDSAinP1363Format");
        s.initSign(account.getPrivate());
        s.update((top + "." + body).getBytes(StandardCharsets.US_ASCII));
        JsonObject out = new JsonObject();
        out.addProperty("protected", top);
        out.addProperty("payload", body);
        out.addProperty("signature", base64(s.sign()));
        return out.toString();
    }

    private static Refused refusal(HttpResponse<String> res) {
        if (res.body().contains("rateLimited")) return new Refused("Too many tries with Let's Encrypt. Wait an hour.");
        String why = "error " + res.statusCode();
        try {
            why = JsonParser.parseString(res.body()).getAsJsonObject().get("detail").getAsString();
        } catch (RuntimeException e) {
            // not one of its own answers
        }
        return new Refused("Let's Encrypt said: " + (why.length() > 140 ? why.substring(0, 140) + "..." : why));
    }

    private static HttpRequest get(String url) {
        return HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20)).build();
    }

    private static JsonObject json(HttpResponse<String> res) throws IOException {
        try {
            return JsonParser.parseString(res.body()).getAsJsonObject();
        } catch (RuntimeException e) {
            throw new IOException("unexpected answer, status " + res.statusCode());
        }
    }

    private static String location(HttpResponse<String> res) throws IOException {
        return res.headers().firstValue("Location").orElseThrow(() -> new IOException("no location"));
    }

    private static String status(JsonObject o) {
        return o.get("status").getAsString();
    }

    private static byte[] sha256(String text) throws GeneralSecurityException {
        return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] bytes32(BigInteger number) {
        byte[] raw = number.toByteArray(), out = new byte[32];
        int n = Math.min(32, raw.length);
        System.arraycopy(raw, raw.length - n, out, 32 - n, n);
        return out;
    }

    static String base64(byte[] data) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(data);
    }
}
