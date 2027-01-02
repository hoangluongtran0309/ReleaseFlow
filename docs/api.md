# REST API

The REST API does everything the pages do, through the same application services. This
page covers the conventions and lists every endpoint; each guide linked below describes
its endpoints' bodies and behavior in full.

## Sessions and CSRF

REST clients use the same session and CSRF policy as the server-rendered pages. Every
write needs a CSRF token, and CSRF protection is never turned off: the only paths excused
are the signed webhook endpoints under `/webhooks/`, which carry no cookie and prove
themselves with an HMAC over the request instead. See
[ADR-0023](adr/0023-scoped-csrf-exemptions.md).

There are no API tokens: a script signs in as a person, with that person's email and
password, and keeps the session cookie.

1. `GET /api/csrf` and keep the session cookie it sets. It answers
   `{"headerName": "X-CSRF-TOKEN", "parameterName": "_csrf", "token"}`.
2. Send the token in that header with every `POST`, `PUT`, and `DELETE`, for example
   `POST /api/registrations`.
3. Sign in through `POST /login` with `email` and `password` form fields and the token.
   It answers with a redirect, never JSON: to `/` when it worked, and to `/login?error`
   when it did not.
4. **Fetch a new token.** Signing in replaces the session and its token, so the token
   from step 1 is now refused with `403 access_denied`.
5. Read the signed-in identity from `GET /api/session`.

With `curl` and `jq`:

```bash
BASE=http://localhost:8080
JAR=$(mktemp)
csrf() { curl -s -c "$JAR" -b "$JAR" "$BASE/api/csrf" | jq -r .token; }

curl -s -c "$JAR" -b "$JAR" -o /dev/null -w '%{redirect_url}\n' \
  -H "X-CSRF-TOKEN: $(csrf)" \
  --data-urlencode "email=$RELEASEFLOW_EMAIL" \
  --data-urlencode "password=$RELEASEFLOW_PASSWORD" \
  "$BASE/login"            # prints $BASE/ when it worked, $BASE/login?error otherwise

TOKEN=$(csrf)               # the signed-in session's token
curl -s -b "$JAR" "$BASE/api/session"
curl -s -b "$JAR" -c "$JAR" -H "X-CSRF-TOKEN: $TOKEN" \
  -H 'Content-Type: application/json' -d '{"name": "Website"}' "$BASE/api/projects"
```

![Running the commands above against a deployment: a CSRF token, signing in, the session, and a new Project](assets/api/api-1-session.gif)

A session ends after 30 minutes without a request, when the application restarts, and
on its next request once the person's [role changes or they are
removed](workspace.md#change-a-role-or-remove-a-member); after that, every call answers `401 authentication_required` until the script signs in
again. `POST /logout` ends it at once. Set `RELEASEFLOW_SESSION_COOKIE_SECURE=true`
whenever the application is served over HTTPS.

The Organization always comes from the signed-in person, never from a request body. A
resource of another Organization is reported as not found, never as forbidden.

## Errors

Every failure under `/api` is `application/problem+json` with a stable `code`:

```json
{
  "title": "Release not found",
  "status": 404,
  "detail": "…",
  "code": "release_not_found"
}
```

`title` and `detail` are written in the reader's [interface
language](workspace.md#interface-language); **`code` never changes**, so match on it.
A validation failure adds `errors`, a map from field to message.
MVC errors include the request path in `instance`, without its query string. An API
failure dispatched to the error controller carries `/error`. Authentication and
access refusals written directly by the security filters omit `instance`.

| Status | Codes that can come from any endpoint |
| --- | --- |
| `400` | `validation_failed` (a field is missing or out of range), `malformed_request` (the body cannot be read), `invalid_parameter` (a path or query parameter is missing or does not convert, such as an ID that is not a UUID) |
| `401` | `authentication_required` (no session) |
| `403` | `access_denied` (an administrator endpoint, or a missing or stale CSRF token) |
| `404` | `not_found` (no such address) |
| `405` | `method_not_allowed` (the address does not take that method) |
| `415` | `unsupported_media_type` (the address does not read a body of that type) |
| `500` | `internal_error` (a fault ReleaseFlow did not foresee; the body never carries the exception behind it) |

A status no endpoint gives itself, such as a `4xx` from the server container, is
`request_failed`.

## Stability

ReleaseFlow has not published a release yet. Versions follow Semantic Versioning, and an
incompatible change to an endpoint is recorded as a `BREAKING CHANGE` that raises the
major version (see [Releasing](../CONTRIBUTING.md#releasing)). An error's `code` never
changes. A minor release only adds to a response: a new field goes beside the one clients
already read rather than changing its shape. A change, for example, keeps
`audienceNarratives` as a map from audience code to narrative text, and
`audienceNarrativeDetails` beside it gives each narrative's `relevance`, `headline`, and
`body`, and `leftOut`, the closing sentence the filter left out, only when there is one
([What each audience reads](release-notes.md#what-each-audience-reads)), and `evidence`, the passage
the AI quoted, empty when it quoted none that is there and absent when nothing was asked
([What a narrative rests on](changes.md#what-a-narrative-rests-on)); Edit
summary accepts either shape in `narratives`, and never takes `leftOut` or `evidence`. Likewise a release gained `glossaries`, and
each note `glossaryStatus` and `glossaryReason`, beside the fields it already had
([Glossary](release-notes.md#glossary)), and each note, revision, and correction preview
`foreignWords`, `null` when not checked
([Words that may not be Vietnamese](release-notes.md#words-that-may-not-be-vietnamese)). A change gained `security`, a release
`upgradeGuideUrl`, `previousReleaseId`, and `previousVersion`, and an audience
`footerTemplateBody` and `footerTemplateVariants`; a request that leaves one of their
fields out keeps working as before ([Footer](release-notes.md#footer)). The API has no version prefix and no
OpenAPI document; this page and the guides are its description. Only `GET /api/automation/runs` is paged; every other list,
the Change Inbox included, returns everything at once.

## Endpoints

Roles: **public** needs no session; **member** needs any signed-in person;
**admin** needs an administrator.

### Account and Organization — [Workspace](workspace.md)

| Method and path | Role |
| --- | --- |
| `GET /api/status` | public |
| `GET /api/csrf` | public |
| `POST /api/registrations` | public |
| `GET /api/session` | member |
| `GET /api/me/ui-locale`, `PUT /api/me/ui-locale` | member |
| `GET /api/organization/output-language` | member |
| `PUT /api/organization/output-language` | admin |
| `GET /api/organization/slug` | member |
| `PUT /api/organization/slug` | admin |
| `GET /api/members`, `GET /api/members/changes` | admin |
| `PUT /api/members/{memberId}/role`, `DELETE /api/members/{memberId}` | admin |
| `GET /api/invitations`, `POST /api/invitations` | admin |
| `POST /api/invitations/{invitationId}/reissue` | admin |
| `DELETE /api/invitations/{invitationId}` | admin |
| `POST /api/public/invitations/inspect`, `POST /api/public/invitations/accept` | public |

### Projects and sources — [Sources](sources.md)

| Method and path | Role |
| --- | --- |
| `GET /api/projects`, `POST /api/projects` | member |
| `GET /api/projects/{projectId}/sources`, `GET /api/projects/{projectId}/sources/{sourceId}` | member |
| `POST /api/projects/{projectId}/sources` | admin |
| `PUT /api/projects/{projectId}/sources/{sourceId}/token` | admin |
| `POST /api/projects/{projectId}/sources/{sourceId}/webhook-secret`, `PUT /api/projects/{projectId}/sources/{sourceId}/webhook-secret` | admin |
| `POST /api/projects/{projectId}/sources/{sourceId}/disconnect`, `POST /api/projects/{projectId}/sources/{sourceId}/reconnect` | admin |
| `GET /api/projects/{projectId}/imports` | member |
| `POST /api/projects/{projectId}/sources/{sourceId}/imports` | admin |
| `POST /api/projects/{projectId}/sources/{sourceId}/imports/resume` | admin |

### Changes — [Changes and review](changes.md)

| Method and path | Role |
| --- | --- |
| `GET /api/projects/{projectId}/changes` | member |
| `POST /api/projects/{projectId}/changes/{changeId}/review` | member |
| `POST /api/projects/{projectId}/changes/{changeId}/exclusion` | admin |
| `DELETE /api/projects/{projectId}/changes/{changeId}/exclusion` | admin |
| `POST /api/projects/{projectId}/changes/{changeId}/ai-classification` | member |
| `POST /api/projects/{projectId}/changes/{changeId}/missing-narratives` | member |
| `GET /api/projects/{projectId}/duplicate-candidates` | member |
| `POST /api/projects/{projectId}/duplicate-candidates/{candidateId}/decision` | member |
| `GET /api/projects/{projectId}/sensitive-paths` | member |
| `PUT /api/projects/{projectId}/sensitive-paths` | admin |
| `GET /api/projects/{projectId}/context` | member |
| `PUT /api/projects/{projectId}/context` | admin |
| `GET /api/categories` | member |
| `POST /api/categories` | admin |
| `PUT /api/categories/{categoryId}`, `DELETE /api/categories/{categoryId}` | admin |
| `POST /api/categories/{categoryId}/unarchive` | admin |
| `GET /api/category-suggestions` | admin |
| `POST /api/category-suggestions/{suggestionId}/decision` | admin |

Each change of `GET …/changes`, and of a release's `GET …/releases/{releaseId}`, has `reviews`:
every review of it, newest first ([ADR-0048](adr/0048-keeping-every-review-of-a-change.md)). A
review has `reviewerId`, `reviewerName`, `reviewedAt`, `origin`, `releaseId`, `releaseVersion`,
`decision`, `note`, `foldedChangeId`, `category` (`code` and `displayName`), `breaking`,
`security`, and `corrected`. `origin` is `INBOX`, `RELEASE_DECISION`, `RELEASE_FOLD`, or
`RECORDED_BEFORE_HISTORY`, a code that is never translated; the last is a change reviewed
before history was kept, as it stood then, whose `corrected` is `null`. The fields that do not
apply to a review's origin are `null`. Other responses that return a change leave `reviews` out.

### Releases and notes — [Release notes](release-notes.md)

| Method and path | Role |
| --- | --- |
| `GET /api/projects/{projectId}/releases`, `POST /api/projects/{projectId}/releases` | member |
| `GET`, `PUT`, `DELETE /api/projects/{projectId}/releases/{releaseId}` | member |
| `PUT /api/projects/{projectId}/releases/{releaseId}/schedule` | member |
| `GET /api/projects/{projectId}/releases/{releaseId}/available-changes` | member |
| `POST /api/projects/{projectId}/releases/{releaseId}/changes` | member |
| `DELETE /api/projects/{projectId}/releases/{releaseId}/changes/{changeId}` | member |
| `POST /api/projects/{projectId}/releases/{releaseId}/request-review` | member |
| `POST /api/projects/{projectId}/releases/{releaseId}/linked-issues/acceptance` | member |
| `PUT /api/projects/{projectId}/releases/{releaseId}/folding-suggestions/{trackerChangeId}/decision` | member; `EXCLUDE` admin |
| `POST /api/projects/{projectId}/releases/{releaseId}/folds` | member; `EXCLUDE` admin |
| `PUT /api/projects/{projectId}/releases/{releaseId}/changes/{changeId}/decision` | member |
| `PUT /api/projects/{projectId}/releases/{releaseId}/changes/{changeId}/summary` | member |
| `POST /api/projects/{projectId}/releases/{releaseId}/approve` | member |
| `POST /api/projects/{projectId}/releases/{releaseId}/return-to-draft` | member |
| `POST /api/projects/{projectId}/releases/{releaseId}/publish` | member |
| `POST /api/projects/{projectId}/releases/{releaseId}/translations/retry` | member |
| `GET /api/projects/{projectId}/releases/{releaseId}/note-previews` | member |
| `GET /api/projects/{projectId}/releases/{releaseId}/notes` | member |
| `PUT /api/projects/{projectId}/releases/{releaseId}/notes/{noteId}` | member |
| `GET /api/projects/{projectId}/releases/{releaseId}/notes/{noteId}/download` | member |
| `GET /api/projects/{projectId}/releases/{releaseId}/notes/{noteId}/revisions` | member |
| `POST /api/projects/{projectId}/releases/{releaseId}/notes/{noteId}/revisions` | admin |
| `GET /api/projects/{projectId}/releases/{releaseId}/notes/{noteId}/correction-preview` | member |
| `POST /api/projects/{projectId}/releases/{releaseId}/notes/{noteId}/translations` | admin |
| `GET /api/projects/{projectId}/releases/{releaseId}/notes/{noteId}/revisions/{revision}` | member |
| `GET /api/projects/{projectId}/releases/{releaseId}/term-checks` | member |
| `POST /api/projects/{projectId}/releases/{releaseId}/term-checks` | admin |
| `GET /api/projects/{projectId}/release-assignments` | member |
| `GET /api/audiences`, `POST /api/audiences` | admin |
| `GET`, `PUT`, `DELETE /api/audiences/{audienceId}` | admin |
| `PUT /api/audiences/{audienceId}/templates/{language}` | admin |
| `POST /api/audiences/{audienceId}/retire`, `POST /api/audiences/{audienceId}/restore` | admin |
| `POST /api/audiences/{audienceId}/reset-to-preset` | admin |
| `POST /api/audiences/preview` | admin |
| `GET /api/organization/release-languages` | member |
| `PUT /api/organization/release-languages` | admin |
| `GET /api/glossary`, `GET /api/glossary/suggestions` | member |
| `POST /api/glossary/kept-terms`, `DELETE /api/glossary/kept-terms/{termId}` | admin |
| `POST /api/glossary/translations`, `DELETE /api/glossary/translations/{translationId}` | admin |

The release detail includes `publicationActionWarnings`. On an `APPROVED` release, it lists
the actions of enabled publication rules for this Project or the whole Organization that would
skip or fail the worker's note check, and the actions behind such a failure that the run would
never reach. Each row has `ruleId`, `ruleName`, `ruleActionId`, zero-based `position`,
`actionType`, `audienceId`, `audienceName`, `language`, `outcome`, `reason`, and
`stopsLaterActions`. Each rule's actions are decided in order, assuming the deliveries before
them succeed, up to its first `FAILED` row, the only one with `stopsLaterActions: true`. Every
later action of that rule is `NOT_REACHED`, whatever it would have done if reached, including
one that would deliver. Rules appear in publication order and actions in rule order.

| `outcome` | `reason` | When it applies |
| --- | --- | --- |
| `SKIPPED` | `audience_retired` | The audience has retired, including when it has no note. |
| `FAILED` | `release_note_missing` | The active audience has no stored note in this language. The run of this rule stops here. |
| `SKIPPED` | `nothing_for_audience` | The ready note follows its template and no included change concerns its audience. |
| `NOT_REACHED` | `null` | An earlier action of the same rule fails. |

A `NOT_REACHED` action is never attempted: its run ends `FAILED` and the action stays `PENDING`
with no attempts. Retrying the run resets only the failed action, which has no note the second
time either, because a run keeps the notes it took when it was created; the actions behind it
are claimed only once it succeeds or is skipped. To have them delivered, edit the rule before
publishing.

The list is empty in other release states or when every action passes these checks.
Publication already waits for an existing note whose translation is pending or failed.
Manual, scheduled, reminder, and signed-call rules are outside the preview. A run action's
`ruleActionId` identifies the same configured action. Its `id` identifies the action within that
run, and its `status` and `errorCode` give the recorded outcome and reason.

`PUT …/releases/{releaseId}` edits a draft, and the summary and `upgradeGuideUrl` of a release
in review or approved ([ADR-0047](adr/0047-editing-an-approved-release.md)); outside a draft, a
different `version` or `previousReleaseId` is `409 release_status_conflict`, and a published
release is `409 release_published`. Once approved, an edit that would translate more than its
new summary, because the Project context or a glossary changed since approval, is
`409 release_edit_retranslates` with `characters` and `languages` until it is sent again with
`"retranslationCharacters"` equal to the current `characters`; nothing is saved before. The
release returns who last changed each field after approval as `summaryChange` and
`upgradeGuideChange` (`name`, `at`, or `null`). A note's `lastEditedAt` is when a person last
edited it, `null` for a note nobody edited and for one edited before Flyway `V42` on a release
already published; its `updatedAt` moves only when its ready text changes, so not while its
language is being translated. See [Editing an approved release](release-notes.md#editing-an-approved-release).

A published note has revisions ([ADR-0046](adr/0046-correcting-a-published-note.md)).
Revision 1 is the note as published: `origin` `PUBLISHED`, no `reason`, and the
publisher's name and time. A later revision is a correction, with its `origin`, `reason`,
`authorName`, and `createdAt`. Wherever a note is read without a number, its `notes`
entry, the download, and what a new automation run carries, the latest revision is the
note, and the note's `revision` says which one it is: `1` until it is corrected. A note of
a release that is not published yet has no revisions (`409 release_status_conflict`), and a
number the note does not have is `404 release_note_not_found`. An administrator corrects a
note with `POST …/revisions` and `{"corrects", "content", "reason"}`, or renders it again from
`GET …/correction-preview?origin=RENDERED` and saves `{"origin": "RENDERED", "corrects",
"previewHash", "reason"}`, and the download takes `?revision={n}`. To translate it again under
today's Project context and glossary, it reads `?origin=TRANSLATED`, which adds `characters` and
`translation` (`NONE`, `PENDING`, `FAILED`, or `READY`), sends the missing texts with
`POST …/notes/{noteId}/translations` and `{"characters": n}` (`202`), and saves
`{"origin": "TRANSLATED", …}`; see [Correcting a published note](release-notes.md#correcting-a-published-note).

`GET …/releases/{releaseId}/term-checks` says what a
[term check](release-notes.md#terms-translated-more-than-one-way) of an approved or published release
would send, and sends nothing. It returns `aiProvider` and `aiModel` (`null` without a provider),
`maxInputTokens`, `maxOutputTokens`, and `languages`, one row per translated language: `ready` (whether
every note is translated), `textCount`, `estimatedTokens`, `textsByTemplateOnly`, `textsNotSent`,
`notesNotIncluded`, `latest`, the last check, or `null`, and `result`, the newest check that succeeded, or
`null`. `result` is `latest` once that succeeded, and stays an earlier one while a new check runs and when
it fails. Each of `textsNotSent` has its
`changeId`, `reference`, `title`, `field`, and `reason`: `NOT_IN_A_NOTE`, `NOT_PRINTED`,
`NOT_TRANSLATED`, or `OTHER_SOURCE_LANGUAGE`; the release's summary has no change.
`textsByTemplateOnly` counts the texts sent because a note's template prints them although the note
wasn't found to hold them. It should be `0`, and a check that isn't logs a warning. `POST` with
`{"language": "vi", "estimatedTokens": n}` asks for a check and answers `202` with the same body. When
the check now needs more than `estimatedTokens`, it is `409 term_check_estimate_grown`, with the
current one. A check over the deployment's limit is `409 term_check_too_large`, with `estimatedTokens`
and `maxInputTokens`.

A check's `status` is `PENDING`, `RUNNING`, `SUCCEEDED`, or `FAILED`. One that succeeded has `terms`,
each a `term` and its `forms`, and every form names by ID the `texts` it was found in; `texts` holds
those pairs once, and `leftOut` the terms the glossary already holds, each with its `entry`. One that
failed has a `failureCode`: `TIMEOUT`, `UNREACHABLE`, `HTTP_STATUS` (with `failureHttpStatus`),
`REFUSED`, `INCOMPLETE`, `INVALID`, `TEXTS_CHANGED`, or `STALLED`. `inputTokens` and `outputTokens` are
what the provider reported, `null` when it didn't. `outdated` is `true` when the translations have
changed since.

### Automation — [Automation](automation.md)

| Method and path | Role |
| --- | --- |
| `GET /api/automation/rules`, `POST /api/automation/rules` | admin |
| `GET`, `PUT`, `DELETE /api/automation/rules/{ruleId}` | admin |
| `POST /api/automation/rules/{ruleId}/enable`, `POST /api/automation/rules/{ruleId}/disable` | admin |
| `POST /api/automation/rules/{ruleId}/execute` | admin |
| `GET`, `POST /api/automation/rules/{ruleId}/corrections` | admin |
| `POST /api/automation/rules/{ruleId}/webhook-secret/rotate` | admin |
| `POST /api/automation/rules/cron-preview` | admin |
| `GET /api/automation/runs`, `GET /api/automation/runs/{runId}` | admin |
| `POST /api/automation/runs/{runId}/retry`, `POST /api/automation/runs/{runId}/cancel` | admin |

A run's action that was skipped is `SKIPPED`, and its `errorCode` says why:
`audience_retired` or `nothing_for_audience`. A skip is not an error and has no Problem
Details; see [Runs](automation.md#runs).
A run's action whose destination could not be reached is `FAILED` with
`destination_unreachable`: nothing was sent, so its retry needs no `confirmUnknown`.
A GitHub Release correction writes nothing, and fails, when the tag has no release or it is a
draft (`github_release_missing`), or when its body is not what the corrected delivery sent
(`github_release_edited`); see [Correcting a GitHub Release](automation.md#correcting-a-github-release).
A Confluence correction writes nothing, and fails, when the page is gone or somebody saved a
version ReleaseFlow did not write (`confluence_page_edited`), when reading the page failed
(`correction_read_failed`), or when the delivery it corrects recorded no link to a page
(`correction_target_unknown`) or a page on another site than the action's
(`correction_target_other_site`), both before any call; see
[Correcting a Confluence page](automation.md#correcting-a-confluence-page).
A Notion correction writes nothing, and fails, when the page is gone, in the trash, archived, or
last edited by anybody but the integration (`notion_page_edited`), when reading the page failed
(`correction_read_failed`), when the content is over Notion's limits (`notion_content_too_large`,
before any call), or when the delivery it corrects recorded no link to a page
(`correction_target_unknown`, before any call); see
[Correcting a Notion page](automation.md#correcting-a-notion-page).
A Notion action that succeeded can have `linkCleanup`: what became of the links Notion added to the
page, which never changes the action's own `status`; see
[The links Notion adds](automation.md#the-links-notion-adds).
An action of a correction run has `kind`: `CORRECTION` when it replaces a delivery, which
`correctsRevision` names, or `FIRST_DELIVERY` when it delivers the latest revision to an action
that was only skipped; see [Delivering a correction](automation.md#delivering-a-correction).

### Signed webhooks

These take no session and no CSRF token; each proves itself with its own secret.
Anything else under `/webhooks/` is refused.

| Method and path | Proof | Guide |
| --- | --- | --- |
| `POST /webhooks/github/{webhookId}` | `X-Hub-Signature-256` | [Sources](sources.md#receive-github-webhooks) |
| `POST /webhooks/gitlab/{webhookId}` | Standard Webhooks headers or `X-Gitlab-Token` | [Sources](sources.md#receive-gitlab-webhooks) |
| `POST /webhooks/linear/{webhookId}` | `Linear-Signature`, delivery, stamp, and workspace | [Sources](sources.md#receive-linear-webhooks) |
| `POST /webhooks/automation/{webhookId}` | `X-ReleaseFlow-Signature-256` | [Automation](automation.md#a-rule-another-system-calls) |
| `GET /webhooks/automation/{webhookId}/runs/{runId}` | `X-ReleaseFlow-Signature-256` | [Automation](automation.md#a-rule-another-system-calls) |

### Public changelog

Anonymous, `GET` only, and never given a session: `/changelog/{slug}`,
`/changelog/{slug}/releases/{entryId}`, `/changelog/{slug}/releases/{entryId}/revisions/{n}`,
and `/changelog/{slug}/rss.xml`. They answer pages and a feed, never Problem Details: an
address nobody answers, and a number that is not an earlier revision, is `404` with no public
caching. An entry is `public, max-age=300` with an `ETag` of
`"{entryId}-{revision}-{language}-{build}"`, the language being the reader's interface language and
`{build}` the first 12 hexadecimal digits of the SHA-256 of the build's version and commit, and
`304` to a matching `If-None-Match`;
an earlier revision is `public, max-age=86400, immutable` with `X-Robots-Tag: noindex`. See
[Public changelog](automation.md#public-changelog) and
[A corrected entry](automation.md#a-corrected-entry).

## Error codes by area

| Area | Status | Codes |
| --- | --- | --- |
| Account | `400` | `output_language_invalid`, `ui_locale_invalid`, `invitation_invalid`, `organization_slug_invalid` |
| Account | `404` | `invitation_not_found`, `member_not_found` |
| Account | `409` | `email_already_registered`, `invitation_already_pending`, `invitation_email_unavailable`, `organization_slug_taken`, `member_last_administrator` |
| Sources | `400` | `gitlab_base_url_invalid`, `gitlab_host_not_allowed`, `jira_site_invalid`, `github_token_rejected`, `gitlab_token_rejected`, `linear_token_rejected`, `jira_token_rejected`, `source_credential_required`, `source_signing_token_invalid` |
| Sources | `404` | `project_not_found`, `source_not_found` |
| Sources | `409` | `github_repository_already_connected`, `gitlab_project_already_connected`, `linear_team_already_connected`, `jira_project_already_connected`, `source_token_missing`, `source_sync_in_progress`, `source_import_not_supported`, `source_import_not_resumable`, `source_disconnected`, `source_not_disconnected`, `source_reconnect_required`, `source_has_no_webhook`, `source_secret_generated`, `source_secret_pasted` |
| Sources | `503` | `github_unavailable`, `gitlab_unavailable`, `jira_unavailable` |
| Webhooks | `400` | `webhook_payload_malformed` |
| Webhooks | `401` | `webhook_signature_invalid` |
| Webhooks | `413` | `webhook_payload_too_large` |
| Webhooks | `422` | `webhook_repository_mismatch` |
| Changes | `400` | `invalid_change_filter`, `invalid_change_review`, `invalid_sensitive_paths` |
| Changes | `404` | `change_not_found`, `duplicate_candidate_not_found` |
| Changes | `409` | `change_processing`, `change_not_eligible_for_ai`, `duplicate_candidate_decided`, `change_excluded`, `change_in_release` |
| Changes | `502` | `ai_classification_failed` |
| Changes | `503` | `ai_classification_unavailable` |
| Categories | `404` | `category_not_found`, `category_suggestion_not_found` |
| Categories | `409` | `category_code_taken`, `category_system`, `category_suggestion_decided` |
| Audiences | `400` | `template_invalid`, `template_narratives_path`, `template_language_not_targeted`, `invalid_release_languages` |
| Audiences | `404` | `audience_not_found` |
| Audiences | `409` | `audience_code_taken`, `audience_limit`, `audience_last`, `audience_last_active`, `audience_already_retired`, `audience_not_retired`, `audience_in_use`, `audience_not_preset` |
| Glossary | `404` | `glossary_term_not_found` |
| Glossary | `409` | `glossary_term_taken`, `glossary_limit` |
| Releases | `400` | `invalid_release_schedule`, `invalid_upgrade_guide_url`, `invalid_previous_release`, `invalid_fold_decision`, `release_note_revision_invalid`, `release_note_correction_origin_invalid`, `term_check_language_invalid` |
| Releases | `404` | `release_not_found`, `release_note_not_found`, `folding_suggestion_not_found`, `linked_issue_not_found` |
| Releases | `409` | `release_status_conflict`, `release_published`, `release_edit_retranslates`, `release_empty`, `release_review_incomplete`, `change_summary_required`, `release_version_taken`, `classification_changed`, `change_not_releasable`, `change_excluded`, `release_note_render_failed`, `release_notes_missing`, `translations_not_ready`, `linked_issue_status_changed`, `release_note_revision_stale`, `release_note_correction_unchanged`, `release_note_manual`, `audience_retired`, `release_note_preview_changed`, `release_note_render_incomplete`, `release_note_translation_grown`, `release_note_language_not_written`, `release_note_translation_unavailable`, `term_check_running`, `term_check_nothing_to_check`, `term_check_estimate_grown`, `term_check_too_large` |
| Releases | `503` | `term_check_unavailable` |

| Automation | `400`, `404`, `409` | See [Automation](automation.md#rest) |
