package com.hoangluongtran0309.releaseflow.automation;

import com.hoangluongtran0309.releaseflow.support.DeadEnds;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every delivery against a destination it cannot reach, and against one that takes the
 * request and then fails. The first never left, so it is a failure anybody may repeat; the
 * second may have arrived, so it stays unknown (ADR-0020, amended 2026-12-09). Each
 * executor is built as the application builds it, so its own timeouts are the ones tried.
 */
class UnreachableDestinationTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(1);
    private static final String TEAMS_CALLBACK =
            "https://contoso.environment.api.powerplatform.com/powerautomate/automations/direct/workflows/a"
                    + "/triggers/manual/paths/invoke?sig=a";
    private static final String ZENDESK_TOKEN = "{\"access_token\":\"zendesk-access-token\"}";

    private final List<DeadEnds> deadEnds = new ArrayList<>();

    @AfterEach
    void closeDeadEnds() {
        deadEnds.forEach(DeadEnds::close);
    }

    /** Ways a call never leaves. */
    enum NeverSent {
        REFUSED, UNRESOLVED, TLS_HANDSHAKE_FAILED, CONNECT_TIMEOUT
    }

    /** Ways a call may have arrived. */
    enum MaybeArrived {
        DROPPED_AFTER_REQUEST, RESET_AFTER_REQUEST, NO_ANSWER
    }

    @ParameterizedTest
    @EnumSource(NeverSent.class)
    void failsADeliveryThatNeverLeft(NeverSent kind) {
        String origin = origin(kind);
        for (Map.Entry<String, Function<String, ActionResult>> delivery : deliveries().entrySet()) {
            ActionResult result = delivery.getValue().apply(origin);

            assertThat(result.outcome()).as(delivery.getKey()).isEqualTo(ExecutionStatus.FAILED);
            assertThat(result.errorCode()).as(delivery.getKey()).isEqualTo(ActionResult.DESTINATION_UNREACHABLE);
        }
    }

    @ParameterizedTest
    @EnumSource(MaybeArrived.class)
    void leavesADeliveryThatMayHaveArrivedUnknown(MaybeArrived kind) {
        for (Map.Entry<String, Function<String, ActionResult>> delivery : deliveries().entrySet()) {
            // A fresh server for each, so one delivery's connection never answers another's.
            ActionResult result = delivery.getValue().apply(origin(kind));

            assertThat(result.outcome()).as(delivery.getKey()).isEqualTo(ExecutionStatus.UNKNOWN);
            assertThat(result.errorCode()).as(delivery.getKey()).isEqualTo(ActionResult.OUTCOME_UNKNOWN);
        }
    }

    @Test
    void aPlaintextServerBehindHttpsStaysUnknown() {
        // The handshake fails, but the client reports it as it reports a dropped answer, so
        // nothing can tell it from one, and it is not taken for proof.
        DeadEnds plaintext = keep(DeadEnds.answersInPlaintext());

        ActionResult result = slack(plaintext.origin("https"));

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.UNKNOWN);
    }

    @ParameterizedTest
    @EnumSource(NeverSent.class)
    void failsAZendeskHelpCentreThatCouldNotBeReachedAsUnreachable(NeverSent kind) {
        // The first call, the token request, never left: not an authentication failure.
        ActionResult result = zendesk(origin(kind));

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(result.errorCode()).isEqualTo(ActionResult.DESTINATION_UNREACHABLE);
    }

    @Test
    void failsAZendeskTokenCallDroppedAfterItsRequestAsAuthUnavailable() {
        // It may have reached Zendesk, but it publishes nothing, so it is still a failure.
        ActionResult result = zendesk(origin(MaybeArrived.DROPPED_AFTER_REQUEST));

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(result.errorCode()).isEqualTo(ZendeskActionExecutor.AUTH_UNAVAILABLE);
    }

    @Test
    void failsAZendeskArticleThatNeverLeftAfterItsTokenCall() {
        // The token call writes nothing, so an article call that cannot connect is a failure.
        DeadEnds zendesk = keep(DeadEnds.answersThenRefuses(ZENDESK_TOKEN));

        ActionResult result = zendesk(zendesk.origin("http"));

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(result.errorCode()).isEqualTo(ActionResult.DESTINATION_UNREACHABLE);
    }

    @Test
    void leavesAZendeskArticleDroppedAfterItsTokenCallUnknown() {
        DeadEnds zendesk = keep(DeadEnds.answersThenDrops(ZENDESK_TOKEN));

        ActionResult result = zendesk(zendesk.origin("http"));

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.UNKNOWN);
        assertThat(result.errorCode()).isEqualTo(ActionResult.OUTCOME_UNKNOWN);
    }

    @ParameterizedTest
    @EnumSource(value = NeverSent.class, names = {"REFUSED", "UNRESOLVED", "CONNECT_TIMEOUT"})
    void failsAnEmailWhoseServerNeverConnected(NeverSent kind) {
        String host = kind == NeverSent.UNRESOLVED ? DeadEnds.UNRESOLVABLE_HOST : "127.0.0.1";
        int port = switch (kind) {
            case REFUSED -> DeadEnds.closedPort();
            case CONNECT_TIMEOUT -> keep(DeadEnds.connectTimeout()).port();
            default -> 25;
        };

        ActionResult result = email(host, port, "A short note.");

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(result.errorCode()).isEqualTo(ActionResult.DESTINATION_UNREACHABLE);
    }

    @Test
    void leavesAnEmailToAServerThatConnectedButNeverGreetedUnknownWithinTheTimeout() {
        DeadEnds silent = keep(DeadEnds.silent());

        long started = System.nanoTime();
        ActionResult result = email("127.0.0.1", silent.port(), "A short note.");

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.UNKNOWN);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(TIMEOUT.multipliedBy(3));
    }

    @Test
    void leavesAnEmailTheServerNeverAnsweredUnknownWithinTheReadTimeout() {
        DeadEnds stalls = keep(DeadEnds.smtpStallsAtData(true));

        long started = System.nanoTime();
        ActionResult result = email("127.0.0.1", stalls.port(), "A short note.");

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.UNKNOWN);
        assertThat(result.errorCode()).isEqualTo(ActionResult.OUTCOME_UNKNOWN);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(TIMEOUT.multipliedBy(3));
    }

    @Test
    void leavesAnEmailTheServerStoppedReadingUnknownWithinTheWriteTimeout() {
        DeadEnds stalls = keep(DeadEnds.smtpStallsAtData(false));
        // Larger than any socket buffer, so the write blocks once the server stops reading.
        String note = "x".repeat(32 * 1024 * 1024);

        long started = System.nanoTime();
        ActionResult result = email("127.0.0.1", stalls.port(), note);

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.UNKNOWN);
        assertThat(result.errorCode()).isEqualTo(ActionResult.OUTCOME_UNKNOWN);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(TIMEOUT.multipliedBy(5));
    }

    private Map<String, Function<String, ActionResult>> deliveries() {
        return Map.of(
                "Slack", this::slack,
                "Microsoft Teams", this::teams,
                "Notion", this::notion,
                "Confluence", this::confluence
        );
    }

    @Test
    void failsADeliveryWhoseTlsHandshakeNeverFinished() {
        // The JDK counts the handshake in its connect timeout, and nothing is written before it ends.
        DeadEnds silent = keep(DeadEnds.silent());

        ActionResult result = slack(silent.origin("https"));

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(result.errorCode()).isEqualTo(ActionResult.DESTINATION_UNREACHABLE);
    }

    private String origin(NeverSent kind) {
        return switch (kind) {
            case REFUSED -> "http://127.0.0.1:" + DeadEnds.closedPort();
            case UNRESOLVED -> "http://" + DeadEnds.UNRESOLVABLE_HOST;
            case TLS_HANDSHAKE_FAILED -> keep(DeadEnds.closesOnAccept()).origin("https");
            case CONNECT_TIMEOUT -> keep(DeadEnds.connectTimeout()).origin("http");
        };
    }

    private String origin(MaybeArrived kind) {
        return switch (kind) {
            case DROPPED_AFTER_REQUEST -> keep(DeadEnds.dropsAfterRequest()).origin("http");
            case RESET_AFTER_REQUEST -> keep(DeadEnds.resetsAfterRequest()).origin("http");
            case NO_ANSWER -> keep(DeadEnds.stallsAfterRequest()).origin("http");
        };
    }

    private ActionResult slack(String origin) {
        SlackActionExecutor executor = new SlackActionExecutor(new SlackWebhookUrl(origin), TIMEOUT);
        return executor.execute(command("A short note.", Map.of(), origin + "/services/T0/B0/secret"));
    }

    private ActionResult teams(String origin) {
        TeamsActionExecutor executor =
                new TeamsActionExecutor(new ObjectMapper(), new TeamsWebhookUrl(), origin, TIMEOUT);
        return executor.execute(command("A short note.", Map.of(), TEAMS_CALLBACK));
    }

    private ActionResult notion(String origin) {
        NotionActionExecutor executor = new NotionActionExecutor(new ObjectMapper(), origin, "2026-03-11", TIMEOUT);
        return executor.execute(command(
                "A short note.",
                Map.of(NotionParentPage.KEY, AutomationIntegrationTestBase.NOTION_PARENT_PAGE),
                "notion-integration-token"
        ));
    }

    private ActionResult confluence(String origin) {
        ConfluenceActionExecutor executor =
                new ConfluenceActionExecutor(new ObjectMapper(), new ConfluenceSite(), origin, TIMEOUT);
        return executor.execute(command(
                "A short note.",
                Map.of(
                        ConfluenceSite.KEY, "https://acme.atlassian.net",
                        ConfluenceActionExecutor.EMAIL_KEY, "releases@example.com",
                        ConfluenceActionExecutor.SPACE_KEY, "42"
                ),
                "confluence-api-token"
        ));
    }

    private ActionResult zendesk(String origin) {
        ZendeskActionExecutor executor = new ZendeskActionExecutor(new ObjectMapper(), origin, TIMEOUT);
        return executor.execute(command(
                "A short note.",
                Map.of(
                        ZendeskTenant.SUBDOMAIN_KEY, "acme",
                        ZendeskTenant.CLIENT_ID_KEY, "releaseflow",
                        ZendeskTenant.SECTION_KEY, "42"
                ),
                "zendesk-client-secret"
        ));
    }

    private ActionResult email(String host, int port, String note) {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(host);
        sender.setPort(port);
        StaticListableBeanFactory beans = new StaticListableBeanFactory(Map.of("mailSender", sender));
        EmailActionExecutor executor = new EmailActionExecutor(
                beans.getBeanProvider(JavaMailSender.class), host, "releases@example.com", TIMEOUT);
        return executor.execute(command(note, Map.of(EmailRecipients.KEY, "team@example.com"), null));
    }

    private DeadEnds keep(DeadEnds deadEnd) {
        deadEnds.add(deadEnd);
        return deadEnd;
    }

    private static ActionCommand command(String note, Map<String, String> configuration, String secret) {
        return new ActionCommand(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                "1.5.0",
                "End users",
                "en",
                note,
                configuration,
                secret
        );
    }
}
