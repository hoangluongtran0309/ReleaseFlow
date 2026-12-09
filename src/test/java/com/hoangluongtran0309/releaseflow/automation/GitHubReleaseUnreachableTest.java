package com.hoangluongtran0309.releaseflow.automation;

import com.hoangluongtran0309.releaseflow.github.GitHubApiClient;
import com.hoangluongtran0309.releaseflow.github.GitHubReleaseResult;
import com.hoangluongtran0309.releaseflow.project.SourceAccess;
import com.hoangluongtran0309.releaseflow.source.SourceCredentials;
import com.hoangluongtran0309.releaseflow.source.SourceType;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A GitHub Release is a read of the tag and then a create. The read writes nothing, so a
 * create that never left is a failure; one that may have arrived stays unknown.
 */
class GitHubReleaseUnreachableTest {

    private final GitHubApiClient gitHub = mock(GitHubApiClient.class);
    private final SourceAccess sources = mock(SourceAccess.class);
    private final GitHubReleaseActionExecutor executor = new GitHubReleaseActionExecutor(gitHub, sources);
    private final ActionCommand command = new ActionCommand(
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
            "1.5.0", "End users", "en", "Notes.",
            Map.of(GitHubReleaseActionExecutor.REPOSITORY, "acme/releaseflow"), null);

    @Test
    void failsACreateThatNeverLeft() {
        createAnswers(GitHubReleaseResult.Status.UNREACHABLE);

        ActionResult result = executor.execute(command);

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(result.errorCode()).isEqualTo(ActionResult.DESTINATION_UNREACHABLE);
    }

    @Test
    void leavesACreateThatMayHaveArrivedUnknown() {
        createAnswers(GitHubReleaseResult.Status.UNAVAILABLE);

        ActionResult result = executor.execute(command);

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.UNKNOWN);
        assertThat(result.errorCode()).isEqualTo(ActionResult.OUTCOME_UNKNOWN);
    }

    private void createAnswers(GitHubReleaseResult.Status status) {
        SourceCredentials credentials = new SourceCredentials(UUID.randomUUID(), SourceType.GITHUB,
                null, null, null, null, "acme", "releaseflow", null, "github_pat_test-token");
        when(sources.findSole(command.organizationId(), command.projectId(), SourceType.GITHUB))
                .thenReturn(Optional.of(credentials));
        when(gitHub.releaseByTag("acme", "releaseflow", "1.5.0", "github_pat_test-token"))
                .thenReturn(new GitHubReleaseResult(GitHubReleaseResult.Status.ABSENT, null));
        when(gitHub.createRelease(anyString(), anyString(), anyString(), any(), anyString()))
                .thenReturn(new GitHubReleaseResult(status, null));
    }
}
