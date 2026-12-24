package com.hoangluongtran0309.releaseflow.configuration;

import com.hoangluongtran0309.releaseflow.support.DeadEnds;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.io.IOException;
import java.net.ConnectException;
import java.net.http.HttpConnectTimeoutException;
import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What tells a call that never left from one that may have arrived. The per-destination
 * cases are in {@code UnreachableDestinationTest}; these pin what the shared parts promise.
 */
class OutboundCallsTest {

    @Test
    void aConnectionGetsHalfTheTimeSoAConnectTimeoutIsRecognised() {
        try (DeadEnds connectTimeout = DeadEnds.connectTimeout()) {
            RestClient client = RestClient.builder()
                    .requestFactory(OutboundCalls.requestFactory(Duration.ofSeconds(1)))
                    .build();

            // With the connection given the whole time, Spring's read timeout, which starts
            // first, would end the call as an ordinary timeout.
            assertThatThrownBy(() -> client.post().uri(connectTimeout.origin("http")).body(Map.of("a", "b"))
                    .retrieve().toBodilessEntity())
                    .isInstanceOfSatisfying(ResourceAccessException.class, exception -> {
                        assertThat(exception.getCause()).isInstanceOf(HttpConnectTimeoutException.class);
                        assertThat(OutboundCalls.neverSent(exception)).isTrue();
                    });
        }
    }

    @Test
    void anAnswerIsNeverTakenForACallThatNeverLeft() {
        assertThat(OutboundCalls.neverSent(
                HttpServerErrorException.create(HttpStatus.BAD_GATEWAY, "Bad Gateway", null, null, null))).isFalse();
    }

    @Test
    void onlyTheExceptionsOwnCauseCounts() {
        // The client wraps what it cannot place in a plain IOException, whatever is under it.
        RestClientException wrapped = new ResourceAccessException("I/O error",
                new IOException("HTTP/1.1 header parser received no bytes", new ConnectException()));

        assertThat(OutboundCalls.neverSent(wrapped)).isFalse();
    }

    @Test
    void nothingCountsAsNeverSentWhileTheJdkMayRetryAnyRequest() {
        RestClientException refused = new ResourceAccessException("I/O error", new ConnectException());
        assertThat(OutboundCalls.neverSent(refused)).isTrue();

        String before = System.getProperty(OutboundCalls.ALL_METHOD_RETRY);
        try {
            // An empty value turns the retries on, as the JDK reads it.
            for (String enabled : new String[]{"", "true", "TRUE"}) {
                System.setProperty(OutboundCalls.ALL_METHOD_RETRY, enabled);
                assertThat(OutboundCalls.neverSent(refused)).as(enabled).isFalse();
            }
            System.setProperty(OutboundCalls.ALL_METHOD_RETRY, "false");
            assertThat(OutboundCalls.neverSent(refused)).isTrue();
        } finally {
            if (before == null) {
                System.clearProperty(OutboundCalls.ALL_METHOD_RETRY);
            } else {
                System.setProperty(OutboundCalls.ALL_METHOD_RETRY, before);
            }
        }
    }

    @Test
    void aMailFailureWithoutAConnectFailureIsNotNeverConnected() {
        assertThat(OutboundCalls.neverConnected(new MailSendException("Failed messages"))).isFalse();
    }

    @Test
    void boundsEverySmtpCall() {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();

        OutboundCalls.bound(sender, Duration.ofSeconds(10));

        assertThat(sender.getJavaMailProperties())
                .containsEntry("mail.smtp.connectiontimeout", "5000")
                .containsEntry("mail.smtp.timeout", "10000")
                .containsEntry("mail.smtp.writetimeout", "10000");
    }
}
