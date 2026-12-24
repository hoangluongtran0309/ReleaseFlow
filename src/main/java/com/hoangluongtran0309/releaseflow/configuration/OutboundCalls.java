package com.hoangluongtran0309.releaseflow.configuration;

import org.eclipse.angus.mail.util.MailConnectException;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;

import javax.net.ssl.SSLHandshakeException;
import java.net.ConnectException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.time.Duration;

/**
 * How a call to a destination is made, and how a call that never left is told from one
 * that may have arrived (ADR-0020, amended 2026-12-09). The two belong together: a
 * connect timeout can only be recognised when the connection is given less time than the
 * whole call, because Spring's read timeout starts before the connection opens and would
 * otherwise end the call first, as an ordinary timeout.
 */
public final class OutboundCalls {

    /**
     * The JDK property that lets its HTTP client send any request again on a new
     * connection. Without it, only {@code GET} and {@code HEAD} are retried after a pooled
     * connection fails, and a connect failure always comes from a connection that never
     * carried the request.
     */
    static final String ALL_METHOD_RETRY = "jdk.httpclient.enableAllMethodRetry";

    private OutboundCalls() {
    }

    /**
     * The connection must open within half of {@code timeout} and the answer arrive within
     * all of it. A redirect proves nothing about who answered, so it is never followed.
     */
    public static JdkClientHttpRequestFactory requestFactory(Duration timeout) {
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder()
                        .connectTimeout(timeout.dividedBy(2))
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build()
        );
        requestFactory.setReadTimeout(timeout);
        return requestFactory;
    }

    /**
     * Whether the request provably never left: no connection opened, a connection that
     * timed out opening, or a TLS handshake that failed before anything was written. Only
     * the exception's own cause counts, never one deeper in the chain, because the client
     * wraps everything it cannot place, a reset after the request included, in a plain
     * {@code IOException}. Anything else may have arrived, and so may a request the JDK
     * was allowed to send again.
     */
    public static boolean neverSent(RestClientException exception) {
        if (!(exception instanceof ResourceAccessException) || allMethodRetry()) {
            return false;
        }
        Throwable cause = exception.getCause();
        return cause instanceof ConnectException
                || cause instanceof HttpConnectTimeoutException
                || cause instanceof SSLHandshakeException;
    }

    /**
     * Whether the mail server was never connected to: it refused, its host did not resolve,
     * or the connection timed out opening. A server that connected and then failed, even
     * before its greeting, is not this.
     */
    public static boolean neverConnected(MailSendException exception) {
        return exception.getCause() instanceof MailConnectException;
    }

    /**
     * Bounds every SMTP call the sender makes as {@link #requestFactory(Duration)} bounds an
     * HTTP one: the connection opens within half of {@code timeout}, and each read and write
     * finishes within all of it.
     */
    public static void bound(JavaMailSenderImpl sender, Duration timeout) {
        String whole = Long.toString(timeout.toMillis());
        sender.getJavaMailProperties().setProperty("mail.smtp.connectiontimeout",
                Long.toString(timeout.dividedBy(2).toMillis()));
        sender.getJavaMailProperties().setProperty("mail.smtp.timeout", whole);
        sender.getJavaMailProperties().setProperty("mail.smtp.writetimeout", whole);
    }

    private static boolean allMethodRetry() {
        // Read as the JDK reads it: an empty value turns retries on.
        String value = System.getProperty(ALL_METHOD_RETRY);
        return value != null && (value.isEmpty() || Boolean.parseBoolean(value));
    }
}
