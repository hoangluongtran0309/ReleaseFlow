package com.hoangluongtran0309.releaseflow.automation;

import com.hoangluongtran0309.releaseflow.audience.MarkdownHtml;
import com.hoangluongtran0309.releaseflow.changelog.CorrectionLine;
import com.hoangluongtran0309.releaseflow.configuration.OutboundCalls;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.util.HtmlUtils;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Sends the release note to a fixed list of addresses over the deployment's own SMTP
 * server. An Action has no mail credentials of its own, so a Rule that needs one can
 * only be enabled once the deployment is configured to send at all. The message carries
 * the note twice: as its Markdown for plain-text readers, and as the same safe HTML
 * Confluence and Zendesk receive for everyone else.
 */
@Component
class EmailActionExecutor implements RuleActionExecutor {

    static final String NOT_CONFIGURED = "email_not_configured";
    static final String RECIPIENTS_INVALID = "email_recipients_invalid";
    static final String REJECTED = "email_rejected";

    private static final Logger log = LoggerFactory.getLogger(EmailActionExecutor.class);

    private final ObjectProvider<JavaMailSender> mailSender;
    private final String host;
    private final String from;

    EmailActionExecutor(
            ObjectProvider<JavaMailSender> mailSender,
            @Value("${spring.mail.host:}") String host,
            @Value("${releaseflow.automation.email.from:}") String from,
            @Value("${releaseflow.automation.timeout}") Duration timeout
    ) {
        this.mailSender = mailSender;
        // JavaMail waits forever by default. The same bound as every other delivery keeps a
        // mail server that stops answering from holding the worker until the server gives up:
        // stale recovery cannot end it, because it runs on the thread the send is holding.
        mailSender.ifAvailable(sender -> {
            if (sender instanceof JavaMailSenderImpl impl) {
                OutboundCalls.bound(impl, timeout);
            }
        });
        this.host = host == null ? "" : host.strip();
        this.from = from == null ? "" : from.strip();
    }

    @Override
    public ActionType actionType() {
        return ActionType.EMAIL;
    }

    @Override
    public void validate(Map<String, String> configuration, String rawSecret) {
        if (rawSecret != null && !rawSecret.isBlank()) {
            throw AutomationActionInvalidException.secretNotAllowed(ActionType.EMAIL);
        }
        EmailRecipients.parse(configuration.get(EmailRecipients.KEY));
    }

    @Override
    public void validateAvailability() {
        if (!configured()) {
            throw AutomationConflictException.emailNotConfigured();
        }
    }

    @Override
    public ActionResult execute(ActionCommand command) {
        requireNoTransaction();
        if (!configured()) {
            return ActionResult.failed(NOT_CONFIGURED);
        }
        final List<String> recipients;
        try {
            recipients = EmailRecipients.parse(command.configuration().get(EmailRecipients.KEY));
        } catch (AutomationActionInvalidException exception) {
            return ActionResult.failed(RECIPIENTS_INVALID);
        }
        JavaMailSender sender = mailSender.getObject();
        MimeMessage message = sender.createMimeMessage();
        try {
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
            helper.setFrom(from);
            helper.setTo(recipients.toArray(String[]::new));
            ActionCommand.Correction correction = command.correction();
            if (correction == null) {
                helper.setSubject("Release " + command.releaseVersion());
                helper.setText(command.noteContent(), emailHtml(command.language(), command.noteContent()));
            } else {
                // A correction is a new message: the corrected subject, then the line before the
                // note (ADR-0046, amended 2026-12-13, part 1).
                String line = CorrectionLine.of(command.language(), correction.correctedAt(), correction.reason());
                helper.setSubject(CorrectionLine.subject(command.language(), command.releaseVersion()));
                helper.setText(line + "\n\n" + command.noteContent(),
                        emailHtml(command.language(), line, command.noteContent()));
            }
        } catch (MessagingException exception) {
            // Nothing has left ReleaseFlow yet, so no recipient can have the note.
            log.warn("Could not compose the email for the note of release {}.", command.releaseId());
            return ActionResult.failed(REJECTED);
        }
        try {
            sender.send(message);
            return ActionResult.succeeded(null);
        } catch (MailSendException exception) {
            if (OutboundCalls.neverConnected(exception)) {
                log.warn("Could not reach the mail server with the note of release {}; nothing was sent.",
                        command.releaseId());
                return ActionResult.failed(ActionResult.DESTINATION_UNREACHABLE);
            }
            // SMTP may have accepted the message for some or all of the recipients.
            log.warn("SMTP did not confirm the note of release {}.", command.releaseId());
            return ActionResult.unknown(ActionResult.OUTCOME_UNKNOWN);
        } catch (MailException exception) {
            log.warn("SMTP refused the note of release {}.", command.releaseId());
            return ActionResult.failed(REJECTED);
        }
    }

    /** The note as a whole HTML document, rendered by the renderer that escapes raw HTML. */
    static String emailHtml(String language, String noteContent) {
        return emailHtml(language, null, noteContent);
    }

    /** The same document with the correction line first, escaped as text: a reason makes no markup. */
    static String emailHtml(String language, String correctionLine, String noteContent) {
        return "<!doctype html><html lang=\"" + HtmlUtils.htmlEscape(language == null ? "" : language)
                + "\"><head><meta charset=\"utf-8\"></head><body>"
                + (correctionLine == null ? "" : "<p>" + HtmlUtils.htmlEscape(correctionLine) + "</p>")
                + MarkdownHtml.render(noteContent)
                + "</body></html>";
    }

    private boolean configured() {
        return !host.isBlank() && !from.isBlank() && mailSender.getIfAvailable() != null;
    }

    private static void requireNoTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("SMTP must not be called inside a database transaction.");
        }
    }
}
