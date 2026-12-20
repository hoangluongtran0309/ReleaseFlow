package com.hoangluongtran0309.releaseflow.automation;

import com.hoangluongtran0309.releaseflow.changelog.CorrectionLine;
import com.hoangluongtran0309.releaseflow.github.GitHubApiClient;
import com.hoangluongtran0309.releaseflow.github.GitHubRelease;
import com.hoangluongtran0309.releaseflow.github.GitHubReleaseResult;
import com.hoangluongtran0309.releaseflow.project.SourceAccess;
import com.hoangluongtran0309.releaseflow.source.SourceCredentials;
import com.hoangluongtran0309.releaseflow.source.SourceType;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Publishes the release note as the GitHub Release of the version's tag, using the
 * access token of the Project's own GitHub source rather than a secret of its own.
 * The body carries a marker naming this Action Run, so a repeat recognises the
 * release it created and a release somebody else made is never overwritten.
 *
 * <p>A correction edits that release's body in place (ADR-0046, amended 2026-12-13, parts 1
 * and 2): the correction line, the note, and the first delivery's marker, written only over the
 * body the corrected delivery sent. The SHA-256 of every body it sends goes with its outcome
 * (V46), so the next correction, or a confirmed retry of this one, knows that body again.
 */
@Component
class GitHubReleaseActionExecutor implements RuleActionExecutor {

    static final String REPOSITORY = "githubRepository";

    static final String SOURCE_MISSING = "github_source_missing";
    static final String SOURCE_DISCONNECTED = "github_source_disconnected";
    static final String TOKEN_MISSING = "github_token_missing";
    static final String RELEASE_CONFLICT = "github_release_conflict";
    // A correction's: the release is gone or a draft, or its body is not what was delivered.
    static final String RELEASE_MISSING = "github_release_missing";
    static final String RELEASE_EDITED = "github_release_edited";
    static final String REJECTED = "github_rejected";
    static final String UNAVAILABLE = "github_unavailable";

    private final GitHubApiClient gitHubApiClient;
    private final SourceAccess sourceAccess;

    GitHubReleaseActionExecutor(GitHubApiClient gitHubApiClient, SourceAccess sourceAccess) {
        this.gitHubApiClient = gitHubApiClient;
        this.sourceAccess = sourceAccess;
    }

    @Override
    public ActionType actionType() {
        return ActionType.GITHUB_RELEASE;
    }

    @Override
    public void validate(Map<String, String> configuration, String rawSecret) {
        if (rawSecret != null && !rawSecret.isBlank()) {
            throw AutomationActionInvalidException.secretNotAllowed(ActionType.GITHUB_RELEASE);
        }
    }

    @Override
    public ActionResult execute(ActionCommand command) {
        String repository = command.configuration().get(REPOSITORY);
        Optional<SourceCredentials> credentials =
                sourceAccess.findSole(command.organizationId(), command.projectId(), SourceType.GITHUB);
        // The repository the Run was created for must still be the Project's only one.
        if (repository == null || credentials.isEmpty() || !repository.equals(repositoryOf(credentials.get()))) {
            // Nothing was called, so this is a failure, never unknown. A source that is only
            // disconnected says so: reconnecting it keeps its name, and a retry then succeeds.
            boolean disconnected = repository != null && sourceAccess.isDisconnected(
                    command.organizationId(), command.projectId(), SourceType.GITHUB, repository);
            return ActionResult.failed(disconnected ? SOURCE_DISCONNECTED : SOURCE_MISSING);
        }
        Optional<String> token = credentials.get().accessToken();
        if (token.isEmpty()) {
            return ActionResult.failed(TOKEN_MISSING);
        }
        String owner = credentials.get().repositoryOwner();
        String name = credentials.get().repositoryName();
        if (command.correction() != null) {
            return correct(command, owner, name, token.get());
        }
        String marker = marker(command.actionRunId());

        GitHubReleaseResult existing =
                gitHubApiClient.releaseByTag(owner, name, command.releaseVersion(), token.get());
        return switch (existing.status()) {
            case FOUND -> reconcile(existing.release(), marker);
            case ABSENT -> create(command, owner, name, token.get(), marker);
            case REJECTED -> ActionResult.failed(REJECTED);
            // Nothing was written, so reading again later is safe.
            case UNAVAILABLE, UNREACHABLE, INVALID_RESPONSE, EXISTS -> ActionResult.failed(UNAVAILABLE);
        };
    }

    private ActionResult create(ActionCommand command, String owner, String name, String token, String marker) {
        String body = firstBody(command.noteContent(), command.actionRunId());
        String sent = sha256(body);
        GitHubReleaseResult created = gitHubApiClient.createRelease(owner, name, command.releaseVersion(), body, token);
        return switch (created.status()) {
            case FOUND -> ActionResult.succeeded(created.release().htmlUrl()).sent(sent);
            // Someone tagged a release between the two calls; read it and see whose it is.
            case EXISTS -> settleRace(owner, name, command.releaseVersion(), token, marker).sent(sent);
            case REJECTED -> ActionResult.failed(REJECTED).sent(sent);
            // The create call never left, so it wrote no release.
            case UNREACHABLE -> ActionResult.failed(ActionResult.DESTINATION_UNREACHABLE);
            // The release may exist: only a person may decide to publish it again.
            case ABSENT, UNAVAILABLE, INVALID_RESPONSE -> ActionResult.unknown(ActionResult.OUTCOME_UNKNOWN).sent(sent);
        };
    }

    /**
     * Edits the release the corrected delivery left, reading it first. The read writes
     * nothing, so any failure of it is a failure. What it finds decides, in this order: no
     * release, or a draft, is gone; the body this action run sent on an earlier attempt means
     * that write landed; a body without the first delivery's marker is somebody else's; a body
     * other than the one the corrected delivery sent was edited by somebody; only the corrected
     * delivery's body is written over.
     */
    private ActionResult correct(ActionCommand command, String owner, String name, String token) {
        ActionCommand.Correction correction = command.correction();
        GitHubReleaseResult read = gitHubApiClient.releaseByTag(owner, name, command.releaseVersion(), token);
        switch (read.status()) {
            case FOUND -> {
            }
            case ABSENT -> {
                return ActionResult.failed(RELEASE_MISSING);
            }
            case REJECTED -> {
                return ActionResult.failed(REJECTED);
            }
            case UNAVAILABLE, UNREACHABLE, INVALID_RESPONSE, EXISTS -> {
                return ActionResult.failed(UNAVAILABLE);
            }
        }
        GitHubRelease release = read.release();
        if (release.draft()) {
            return ActionResult.failed(RELEASE_MISSING);
        }
        String found = sha256(release.body());
        if (found.equals(correction.sentBodySha256())) {
            return ActionResult.succeeded(release.htmlUrl());
        }
        UUID first = correction.firstDeliveryActionRunId();
        if (first == null || release.body() == null || !release.body().contains(marker(first))) {
            return ActionResult.failed(RELEASE_CONFLICT);
        }
        if (!found.equals(correctedBodySha256(correction))) {
            return ActionResult.failed(RELEASE_EDITED);
        }
        if (release.id() <= 0) {
            // Nothing names the release to edit; nothing was written.
            return ActionResult.failed(UNAVAILABLE);
        }
        String body = correctedBody(command.language(), command.noteContent(), correction);
        String sent = sha256(body);
        GitHubReleaseResult edited = gitHubApiClient.updateReleaseBody(owner, name, release.id(), body, token);
        return switch (edited.status()) {
            case FOUND -> ActionResult.succeeded(edited.release().htmlUrl()).sent(sent);
            case ABSENT -> ActionResult.failed(RELEASE_MISSING).sent(sent);
            case REJECTED, EXISTS -> ActionResult.failed(REJECTED).sent(sent);
            // The edit never left, so it changed nothing.
            case UNREACHABLE -> ActionResult.failed(ActionResult.DESTINATION_UNREACHABLE);
            // The edit may have landed: only a person may decide to send it again.
            case UNAVAILABLE, INVALID_RESPONSE -> ActionResult.unknown(ActionResult.OUTCOME_UNKNOWN).sent(sent);
        };
    }

    /**
     * What the corrected delivery left there: the SHA-256 it recorded, or, for a delivery from
     * before V46, which was a first delivery, its body rebuilt. GitHub was confirmed to keep a
     * body byte for byte (amended 2026-12-13, part 7), so nothing else is allowed for.
     */
    private static String correctedBodySha256(ActionCommand.Correction correction) {
        if (correction.correctedSentBodySha256() != null) {
            return correction.correctedSentBodySha256();
        }
        return correction.correctedNoteContent() == null
                ? null
                : sha256(firstBody(correction.correctedNoteContent(), correction.correctsActionRunId()));
    }

    static String firstBody(String noteContent, UUID actionRunId) {
        return noteContent + "\n\n" + marker(actionRunId);
    }

    /**
     * The correction line, the note, and the first delivery's marker, so every later correction
     * finds the same release. The line holds a person's reason, so it is escaped as Markdown.
     */
    static String correctedBody(String language, String noteContent, ActionCommand.Correction correction) {
        String line = CorrectionLine.of(language, correction.correctedAt(), correction.reason());
        return escapeLine(line) + "\n\n" + noteContent + "\n\n" + marker(correction.firstDeliveryActionRunId());
    }

    /**
     * One line of Markdown that reads as written: line breaks become spaces, so nothing in it
     * starts a block, and every character that could start inline Markdown or HTML, a comment
     * included, is escaped with a backslash, which GitHub drops when it renders.
     */
    static String escapeLine(String text) {
        String line = text.replaceAll("[\\r\\n]+", " ");
        StringBuilder escaped = new StringBuilder(line.length() + 16);
        for (int index = 0; index < line.length(); index++) {
            char character = line.charAt(index);
            if ("\\`*_[]<>&~".indexOf(character) >= 0) {
                escaped.append('\\');
            }
            escaped.append(character);
        }
        return escaped.toString();
    }

    /** The SHA-256 of a body as GitHub keeps it, with {@code \n} line endings, in lowercase hexadecimal. */
    static String sha256(String body) {
        String normalized = body == null ? "" : body.replace("\r\n", "\n");
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(normalized.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("Every Java platform provides SHA-256.", impossible);
        }
    }

    private ActionResult settleRace(String owner, String name, String tag, String token, String marker) {
        GitHubReleaseResult existing = gitHubApiClient.releaseByTag(owner, name, tag, token);
        return existing.status() == GitHubReleaseResult.Status.FOUND
                ? reconcile(existing.release(), marker)
                : ActionResult.unknown(ActionResult.OUTCOME_UNKNOWN);
    }

    // A release this Action Run wrote is the delivery; anything else is somebody's work.
    private static ActionResult reconcile(GitHubRelease release, String marker) {
        String body = release.body() == null ? "" : release.body();
        return body.contains(marker)
                ? ActionResult.succeeded(release.htmlUrl())
                : ActionResult.failed(RELEASE_CONFLICT);
    }

    private static String repositoryOf(SourceCredentials credentials) {
        return credentials.repositoryOwner() + "/" + credentials.repositoryName();
    }

    static String marker(UUID actionRunId) {
        return "<!-- releaseflow-action:" + actionRunId + " -->";
    }
}
