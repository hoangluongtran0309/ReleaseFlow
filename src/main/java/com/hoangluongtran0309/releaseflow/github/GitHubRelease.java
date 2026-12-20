package com.hoangluongtran0309.releaseflow.github;

/**
 * A GitHub Release as ReleaseFlow reads it back: its ID, which an edit names, where it is,
 * what it says, and whether it is a draft, which a correction treats as gone.
 */
public record GitHubRelease(long id, String htmlUrl, String body, boolean draft) {
}
