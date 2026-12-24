package com.hoangluongtran0309.releaseflow.github;

import com.hoangluongtran0309.releaseflow.source.ChangedFile;
import com.hoangluongtran0309.releaseflow.source.ChangedFileKind;
import com.hoangluongtran0309.releaseflow.source.ChangedFiles;
import com.hoangluongtran0309.releaseflow.source.ProviderAccess;
import com.hoangluongtran0309.releaseflow.source.ProviderListing;
import com.hoangluongtran0309.releaseflow.support.DeadEnds;
import com.hoangluongtran0309.releaseflow.support.GitHubStub;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ExtendWith(OutputCaptureExtension.class)
class GitHubApiClientTest {

    private static final String TOKEN = "github_pat_test-token";
    private static final GitHubStub GITHUB = GitHubStub.start();

    private final GitHubApiClient client = client(Duration.ofSeconds(2));

    @AfterAll
    static void stopStub() {
        GITHUB.close();
    }

    @BeforeEach
    void resetStub() {
        GITHUB.reset();
    }

    @Test
    void listsFilesWithGitHubHeadersAndTheToken() {
        GITHUB.respondWithFiles("src/App.java", "README.md");

        ChangedFiles files = client.pullRequestFiles("acme", "releaseflow", 42, TOKEN);

        assertThat(files.isCollected()).isTrue();
        assertThat(files.files()).containsExactly(
                new ChangedFile("src/App.java", null, ChangedFileKind.MODIFIED),
                new ChangedFile("README.md", null, ChangedFileKind.MODIFIED)
        );
        GitHubStub.RecordedRequest request = GITHUB.requests().getFirst();
        assertThat(request.path()).isEqualTo("/repos/acme/releaseflow/pulls/42/files");
        assertThat(request.query()).isEqualTo("per_page=100&page=1");
        assertThat(request.authorization()).isEqualTo("Bearer " + TOKEN);
        assertThat(request.accept()).isEqualTo("application/vnd.github+json");
        assertThat(request.apiVersion()).isEqualTo("2022-11-28");
    }

    @Test
    void mapsRenamesAndPreviousPaths() {
        GITHUB.respondWithRename("src/security/Filter.java", "src/Filter.java");

        ChangedFiles files = client.pullRequestFiles("acme", "releaseflow", 42, TOKEN);

        assertThat(files.files()).containsExactly(
                new ChangedFile("src/Filter.java", "src/security/Filter.java", ChangedFileKind.RENAMED)
        );
    }

    @Test
    void followsPagesUntilAShortPage() {
        GITHUB.respondWithFileCount(450);

        ChangedFiles files = client.pullRequestFiles("acme", "releaseflow", 42, TOKEN);

        assertThat(files.files()).hasSize(450);
        assertThat(GITHUB.fileRequests()).extracting(GitHubStub.RecordedRequest::query).containsExactly(
                "per_page=100&page=1",
                "per_page=100&page=2",
                "per_page=100&page=3",
                "per_page=100&page=4",
                "per_page=100&page=5"
        );
    }

    @Test
    void aFullPageIsFollowedByTheNextOne() {
        GITHUB.respondWithFileCount(100);

        ChangedFiles files = client.pullRequestFiles("acme", "releaseflow", 42, TOKEN);

        assertThat(files.files()).hasSize(100);
        assertThat(GITHUB.fileRequests()).hasSize(2);
    }

    @Test
    void reportsAPossiblyTruncatedListAsUnavailable() {
        GITHUB.respondWithFileCount(500);

        ChangedFiles files = client.pullRequestFiles("acme", "releaseflow", 42, TOKEN);

        assertThat(files.isCollected()).isFalse();
        assertThat(files.failure()).isEqualTo(ChangedFiles.TOO_MANY_FILES);
        assertThat(files.retryable()).isFalse();
        assertThat(GITHUB.fileRequests()).hasSize(5);
    }

    @ParameterizedTest
    @ValueSource(ints = {500, 502, 503, 429})
    void serverErrorsAndRateLimitsAreRetryable(int status) {
        GITHUB.failFiles(status);

        ChangedFiles files = client.pullRequestFiles("acme", "releaseflow", 42, TOKEN);

        assertThat(files.failure()).isEqualTo(ChangedFiles.GITHUB_UNAVAILABLE);
        assertThat(files.retryable()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403, 404})
    void refusalsAreFinal(int status) {
        GITHUB.failFiles(status);

        ChangedFiles files = client.pullRequestFiles("acme", "releaseflow", 42, TOKEN);

        assertThat(files.failure()).isEqualTo(ChangedFiles.ACCESS_REJECTED);
        assertThat(files.retryable()).isFalse();
    }

    @Test
    void aRateLimitedForbiddenIsRetryable() {
        GITHUB.failFiles(403, Map.of("x-ratelimit-remaining", "0"));

        ChangedFiles files = client.pullRequestFiles("acme", "releaseflow", 42, TOKEN);

        assertThat(files.failure()).isEqualTo(ChangedFiles.GITHUB_UNAVAILABLE);
        assertThat(files.retryable()).isTrue();
    }

    @Test
    void aTimeoutIsRetryable() {
        GITHUB.respondWithFiles("src/App.java");
        GITHUB.delay(Duration.ofMillis(800));

        ChangedFiles files = client(Duration.ofMillis(200)).pullRequestFiles("acme", "releaseflow", 42, TOKEN);

        assertThat(files.failure()).isEqualTo(ChangedFiles.GITHUB_UNAVAILABLE);
        assertThat(files.retryable()).isTrue();
    }

    @Test
    void checksPullRequestAccess() {
        assertThat(client.checkPullRequestAccess("acme", "releaseflow", TOKEN)).isEqualTo(ProviderAccess.GRANTED);

        GitHubStub.RecordedRequest request = GITHUB.requests().getFirst();
        assertThat(request.path()).isEqualTo("/repos/acme/releaseflow/pulls");
        assertThat(request.query()).isEqualTo("state=closed&per_page=1");
        assertThat(request.authorization()).isEqualTo("Bearer " + TOKEN);
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403, 404})
    void rejectedAccessIsReported(int status) {
        GITHUB.failAccessCheck(status);

        assertThat(client.checkPullRequestAccess("acme", "releaseflow", TOKEN)).isEqualTo(ProviderAccess.REJECTED);
    }

    @ParameterizedTest
    @ValueSource(ints = {500, 503, 429})
    void unavailableAccessCheckIsReported(int status) {
        GITHUB.failAccessCheck(status);

        assertThat(client.checkPullRequestAccess("acme", "releaseflow", TOKEN)).isEqualTo(ProviderAccess.UNAVAILABLE);
    }

    @Test
    void refusesToCallGitHubInsideATransaction() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThatThrownBy(() -> client.pullRequestFiles("acme", "releaseflow", 42, TOKEN))
                    .isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> client.checkPullRequestAccess("acme", "releaseflow", TOKEN))
                    .isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> client.updateReleaseBody("acme", "releaseflow", 42, "Notes.", TOKEN))
                    .isInstanceOf(IllegalStateException.class);
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
        assertThat(GITHUB.requests()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"refused", "unresolved", "tls", "connect-timeout"})
    void aCreateThatNeverLeftIsUnreachable(String kind, CapturedOutput output) {
        try (DeadEnds closesOnAccept = DeadEnds.closesOnAccept(); DeadEnds connectTimeout = DeadEnds.connectTimeout()) {
            String baseUrl = switch (kind) {
                case "refused" -> "http://127.0.0.1:" + DeadEnds.closedPort();
                case "unresolved" -> "http://" + DeadEnds.UNRESOLVABLE_HOST;
                case "tls" -> closesOnAccept.origin("https");
                default -> connectTimeout.origin("http");
            };

            GitHubReleaseResult created = client(baseUrl, Duration.ofSeconds(1))
                    .createRelease("acme", "releaseflow", "1.5.0", "Notes.", TOKEN);

            assertThat(created.status()).isEqualTo(GitHubReleaseResult.Status.UNREACHABLE);
            assertThat(output).contains(
                    "Could not reach GitHub to create the release of acme/releaseflow tagged 1.5.0; nothing was sent.");
        }
    }

    @Test
    void aCreateThatMayHaveArrivedIsUnavailable(CapturedOutput output) {
        try (DeadEnds drops = DeadEnds.dropsAfterRequest()) {
            GitHubReleaseResult created = client(drops.origin("http"), Duration.ofSeconds(1))
                    .createRelease("acme", "releaseflow", "1.5.0", "Notes.", TOKEN);

            assertThat(created.status()).isEqualTo(GitHubReleaseResult.Status.UNAVAILABLE);
            // It may have been created, so the log does not say otherwise.
            assertThat(output).contains("Could not reach GitHub to create the release of acme/releaseflow tagged 1.5.0.")
                    .doesNotContain("nothing was sent");
        }
    }

    @Test
    void readsAReleasesIdAndWhetherItIsADraftAndEditsOnlyItsBody() {
        GITHUB.publishedRelease("1.5.0", "Notes.\n\n<!-- releaseflow-action:x -->");

        GitHubReleaseResult read = client.releaseByTag("acme", "releaseflow", "1.5.0", TOKEN);
        assertThat(read.status()).isEqualTo(GitHubReleaseResult.Status.FOUND);
        assertThat(read.release().id()).isPositive();
        assertThat(read.release().draft()).isFalse();

        GitHubReleaseResult edited = client.updateReleaseBody("acme", "releaseflow", read.release().id(),
                "Corrected.", TOKEN);

        assertThat(edited.status()).isEqualTo(GitHubReleaseResult.Status.FOUND);
        assertThat(edited.release().body()).isEqualTo("Corrected.");
        assertThat(GITHUB.releaseBody("1.5.0")).isEqualTo("Corrected.");
        GitHubStub.RecordedRequest request = GITHUB.releaseRequests().getLast();
        assertThat(request.method()).isEqualTo("PATCH");
        assertThat(request.path()).isEqualTo("/repos/acme/releaseflow/releases/" + read.release().id());
        assertThat(request.authorization()).isEqualTo("Bearer " + TOKEN);
        assertThat(request.apiVersion()).isEqualTo("2022-11-28");

        GITHUB.draftRelease("1.5.0");
        assertThat(client.releaseByTag("acme", "releaseflow", "1.5.0", TOKEN).release().draft()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403, 409, 422, 429, 500, 502, 503})
    void endsARefusedEditAsRejectedAndAFailedOneAsUnavailable(int status) {
        GITHUB.publishedRelease("1.5.0", "Notes.");
        long id = client.releaseByTag("acme", "releaseflow", "1.5.0", TOKEN).release().id();
        GITHUB.failReleaseUpdate(status, false);

        GitHubReleaseResult edited = client.updateReleaseBody("acme", "releaseflow", id, "Corrected.", TOKEN);

        // A 4xx wrote nothing; a 5xx may have written it.
        assertThat(edited.status()).isEqualTo(status < 500
                ? GitHubReleaseResult.Status.REJECTED
                : GitHubReleaseResult.Status.UNAVAILABLE);
        assertThat(GITHUB.releaseBody("1.5.0")).isEqualTo("Notes.");
    }

    @Test
    void endsAnEditOfAReleaseThatIsGoneAsAbsent() {
        assertThat(client.updateReleaseBody("acme", "releaseflow", 42, "Corrected.", TOKEN).status())
                .isEqualTo(GitHubReleaseResult.Status.ABSENT);
    }

    @ParameterizedTest
    @ValueSource(strings = {"refused", "unresolved", "tls", "connect-timeout"})
    void anEditThatNeverLeftIsUnreachable(String kind, CapturedOutput output) {
        try (DeadEnds closesOnAccept = DeadEnds.closesOnAccept(); DeadEnds connectTimeout = DeadEnds.connectTimeout()) {
            String baseUrl = switch (kind) {
                case "refused" -> "http://127.0.0.1:" + DeadEnds.closedPort();
                case "unresolved" -> "http://" + DeadEnds.UNRESOLVABLE_HOST;
                case "tls" -> closesOnAccept.origin("https");
                default -> connectTimeout.origin("http");
            };

            GitHubReleaseResult edited = client(baseUrl, Duration.ofSeconds(1))
                    .updateReleaseBody("acme", "releaseflow", 42, "Corrected.", TOKEN);

            assertThat(edited.status()).isEqualTo(GitHubReleaseResult.Status.UNREACHABLE);
            assertThat(output).contains("Could not reach GitHub to edit release 42 of acme/releaseflow; nothing was sent.");
        }
    }

    @Test
    void anEditThatMayHaveArrivedIsUnavailable(CapturedOutput output) {
        try (DeadEnds drops = DeadEnds.dropsAfterRequest()) {
            GitHubReleaseResult edited = client(drops.origin("http"), Duration.ofSeconds(1))
                    .updateReleaseBody("acme", "releaseflow", 42, "Corrected.", TOKEN);

            assertThat(edited.status()).isEqualTo(GitHubReleaseResult.Status.UNAVAILABLE);
            assertThat(output).contains("Could not reach GitHub to edit release 42 of acme/releaseflow.")
                    .doesNotContain("nothing was sent");
        }
    }

    private static GitHubApiClient client(Duration timeout) {
        return client(GITHUB.baseUrl(), timeout);
    }

    private static GitHubApiClient client(String baseUrl, Duration timeout) {
        return new GitHubApiClient(baseUrl, timeout, new ObjectMapper(), Clock.systemUTC());
    }
}
