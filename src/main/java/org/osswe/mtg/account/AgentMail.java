package org.osswe.mtg.account;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Sends with agentmail.to, see https://docs.agentmail.to/api-reference/inboxes/messages/send. The key only needs the rights to send and to
 * delete messages in one inbox. A message is deleted there a while after it was sent, so that the addresses of the players do not pile up.
 */
public final class AgentMail implements Mail {
    private static final Logger LOG = LoggerFactory.getLogger(AgentMail.class);
    private static final Duration PATIENCE = Duration.ofSeconds(15);

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(PATIENCE).build();
    private final String messages;
    private final String key;
    private final Duration kept;
    private final ScheduledExecutorService later = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("mail").factory());

    public AgentMail(String url, String inbox, String key, Duration kept) {
        messages = url + "/v0/inboxes/" + encoded(inbox) + "/messages/";
        this.key = key;
        this.kept = kept;
    }

    @Override
    public void send(String to, String subject, String text) throws IOException {
        String body = JsonMapper.shared().writeValueAsString(Map.of("to", to, "subject", subject, "text", text));
        HttpResponse<String> answer = call(HttpRequest.newBuilder(URI.create(messages + "send")).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)));
        // The answer can contain the address, so only the code is told.
        if (answer.statusCode() != 200) throw new IOException("AgentMail answered " + answer.statusCode() + " " + read(answer.body()).path("code").asString(""));
        String id = read(answer.body()).path("message_id").asString("");
        if (!id.isEmpty()) later.schedule(() -> delete(id), kept.toMillis(), TimeUnit.MILLISECONDS);
    }

    private void delete(String id) {
        try {
            int status = call(HttpRequest.newBuilder(URI.create(messages + encoded(id))).DELETE()).statusCode();
            if (status / 100 != 2) LOG.warn("A sent message could not be deleted at AgentMail: {}", status);
        } catch (IOException | RuntimeException failure) {
            LOG.warn("A sent message could not be deleted at AgentMail: {}", failure.toString());
        }
    }

    private HttpResponse<String> call(HttpRequest.Builder request) throws IOException {
        try {
            return client.send(request.header("Authorization", "Bearer " + key).timeout(PATIENCE).build(), HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new IOException(stopped);
        }
    }

    private static JsonNode read(String body) {
        try {
            return JsonMapper.shared().readTree(body);
        } catch (JacksonException other) {
            return JsonMapper.shared().createObjectNode();
        }
    }

    private static String encoded(String text) { return URLEncoder.encode(text, StandardCharsets.UTF_8).replace("+", "%20"); }
}
