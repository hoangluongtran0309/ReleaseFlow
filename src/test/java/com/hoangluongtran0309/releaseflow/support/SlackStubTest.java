package com.hoangluongtran0309.releaseflow.support;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The stub is shared by every automation test, so a request one test left waiting must never
 * be counted in the next one's messages.
 */
class SlackStubTest {

    private final SlackStub slack = SlackStub.start();
    private final HttpClient client = HttpClient.newHttpClient();

    @AfterEach
    void stop() {
        slack.close();
        client.close();
    }

    @Test
    void aRequestStillWaitingAtAResetIsWokenAndRecordsNothing() throws Exception {
        slack.delay(Duration.ofSeconds(30));
        CompletableFuture<HttpResponse<Void>> stale = client.sendAsync(post("left over"),
                HttpResponse.BodyHandlers.discarding());
        awaitWaiting(1);

        slack.reset();

        // Answered at once, long before its delay was up, and not as a delivery.
        assertThat(stale.get(5, TimeUnit.SECONDS).statusCode()).isEqualTo(503);
        assertThat(client.send(post("fresh"), HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(200);
        assertThat(slack.messages()).containsExactly("fresh");
    }

    @Test
    void requestsDelayedWithinOneTestWaitSideBySideAndAreRecorded() throws Exception {
        slack.delay(Duration.ofSeconds(1));
        CompletableFuture<HttpResponse<Void>> first = client.sendAsync(post("one"), HttpResponse.BodyHandlers.discarding());
        CompletableFuture<HttpResponse<Void>> second = client.sendAsync(post("two"), HttpResponse.BodyHandlers.discarding());
        // Both are held at once: a waiting request does not keep the other out.
        awaitWaiting(2);

        assertThat(first.get(5, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        assertThat(second.get(5, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        assertThat(slack.messages()).containsExactlyInAnyOrder("one", "two");
    }

    private HttpRequest post(String text) {
        return HttpRequest.newBuilder(URI.create(slack.baseUrl() + "/services/T0/B0/secret"))
                .POST(HttpRequest.BodyPublishers.ofString("{\"text\":\"" + text + "\"}"))
                .build();
    }

    private void awaitWaiting(int requests) throws InterruptedException {
        for (int attempt = 0; attempt < 200 && slack.waiting() != requests; attempt++) {
            Thread.sleep(10);
        }
        assertThat(slack.waiting()).as("the delayed requests reached the stub").isEqualTo(requests);
    }
}
