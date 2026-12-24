package com.hoangluongtran0309.releaseflow.automation;

import com.hoangluongtran0309.releaseflow.changelog.CorrectionLine;
import com.hoangluongtran0309.releaseflow.configuration.OutboundCalls;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.net.URI;
import java.time.Duration;
import java.util.Map;

/**
 * Posts the release note to a Slack channel through an incoming webhook. The webhook
 * URL is the Action's secret; it is checked against Slack's own hosts again here, so
 * a URL that changed in the database cannot send the note anywhere else.
 */
@Component
class SlackActionExecutor implements RuleActionExecutor {

    static final int MAX_MESSAGE_LENGTH = 39_000;
    static final String MESSAGE_TOO_LONG = "slack_message_too_long";
    static final String REJECTED = "slack_rejected";
    static final String WEBHOOK_INVALID = "slack_webhook_invalid";

    private static final Logger log = LoggerFactory.getLogger(SlackActionExecutor.class);

    private final RestClient restClient;
    private final SlackWebhookUrl webhookUrl;

    SlackActionExecutor(SlackWebhookUrl webhookUrl, @Value("${releaseflow.automation.timeout}") Duration timeout) {
        this.webhookUrl = webhookUrl;
        JdkClientHttpRequestFactory requestFactory = OutboundCalls.requestFactory(timeout);
        this.restClient = RestClient.builder().requestFactory(requestFactory).build();
    }

    @Override
    public ActionType actionType() {
        return ActionType.SLACK;
    }

    @Override
    public void validate(Map<String, String> configuration, String rawSecret) {
        webhookUrl.validated(rawSecret);
    }

    @Override
    public ActionResult execute(ActionCommand command) {
        requireNoTransaction();
        final URI webhook;
        try {
            webhook = webhookUrl.validated(command.rawSecret());
        } catch (AutomationActionInvalidException exception) {
            return ActionResult.failed(WEBHOOK_INVALID);
        }
        String text = command.correction() == null
                ? slackMessage(command.releaseVersion(), command.noteContent())
                : slackCorrection(command.language(), command.releaseVersion(), command.noteContent(),
                        command.correction());
        if (text.length() > MAX_MESSAGE_LENGTH) {
            return ActionResult.failed(MESSAGE_TOO_LONG);
        }
        try {
            ResponseEntity<Void> response = restClient.post()
                    .uri(webhook)
                    .body(Map.of("text", text))
                    .retrieve()
                    .toBodilessEntity();
            if (response.getStatusCode().is2xxSuccessful()) {
                return ActionResult.succeeded(null);
            }
            // A redirect is not followed, so the message went nowhere.
            log.warn("Slack answered HTTP {} for the note of release {}.",
                    response.getStatusCode().value(), command.releaseId());
            return ActionResult.failed(REJECTED);
        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();
            if (exception.getStatusCode().is5xxServerError()) {
                // Slack may have posted the message before it failed to answer.
                log.warn("Slack answered HTTP {} for the note of release {}.", status, command.releaseId());
                return ActionResult.unknown(ActionResult.OUTCOME_UNKNOWN);
            }
            log.warn("Slack refused the note of release {} with HTTP {}.", command.releaseId(), status);
            return ActionResult.failed(REJECTED);
        } catch (RestClientException exception) {
            if (OutboundCalls.neverSent(exception)) {
                log.warn("Could not reach Slack with the note of release {}; nothing was sent.", command.releaseId());
                return ActionResult.failed(ActionResult.DESTINATION_UNREACHABLE);
            }
            // Slack may have posted the message before the connection failed.
            log.warn("Could not reach Slack with the note of release {}.", command.releaseId());
            return ActionResult.unknown(ActionResult.OUTCOME_UNKNOWN);
        }
    }

    /**
     * The note in Slack's mrkdwn. A note that opens with a heading already names the
     * release; any other is given the version as its title.
     */
    static String slackMessage(String releaseVersion, String noteContent) {
        String body = SlackMrkdwn.render(noteContent);
        if (SlackMrkdwn.startsWithHeading(noteContent)) {
            return body;
        }
        String title = "*Release " + SlackMrkdwn.escape(releaseVersion) + "*";
        return body.isEmpty() ? title : title + "\n\n" + body;
    }

    /**
     * A correction is a new message (ADR-0046, amended 2026-12-13, part 1): the corrected
     * subject, the correction line, then the note. The reason is a person's text, so it is
     * escaped like the version and can make no link or mention.
     */
    static String slackCorrection(String language, String releaseVersion, String noteContent,
                                  ActionCommand.Correction correction) {
        String title = "*" + SlackMrkdwn.escape(CorrectionLine.subject(language, releaseVersion)) + "*";
        String line = SlackMrkdwn.escape(CorrectionLine.of(language, correction.correctedAt(), correction.reason()));
        String body = SlackMrkdwn.render(noteContent);
        return body.isEmpty() ? title + "\n\n" + line : title + "\n\n" + line + "\n\n" + body;
    }

    private static void requireNoTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Slack must not be called inside a database transaction.");
        }
    }
}
