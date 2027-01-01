# Automation

Rules deliver a published release note where its readers already are, and a public
changelog publishes it for anybody to read.

## Rules

A rule delivers a published release note where its readers already are. Open
**Automation** in the sidebar, which administrators alone can see. A rule names
what makes it run, the project it watches (or every project), and the actions it
carries out, in order. Each action names the audience and language whose note it
delivers.

![The automation rules with their triggers and whether each is enabled; a webhook path is covered](assets/automation/a-1-rules.webp)

Five things can make a rule run:

| Runs when | What it needs | What happens |
| --- | --- | --- |
| Release published | Nothing | Every matching rule fires once per release |
| Run by hand | A published release and a request ID | The same request ID is the same run, never a second delivery |
| On a schedule | One published release, a six-field cron expression, and an IANA time zone | The release is delivered again on that schedule. Firings missed while ReleaseFlow was down become one catch-up run |
| Before a planned release | A notice of 0 to 365 days | An approved release with a planned time is announced that long before it. Moving the release earns one more reminder |
| Called by another system | Nothing; ReleaseFlow mints the path and the secret | A signed call names a published release and starts a run |

A schedule and a reminder take only the actions that tell people something —
Slack, email, and Microsoft Teams: nobody is watching
when they go off. A schedule takes its project from the release it repeats.
**Preview next run** on the page, or `POST /api/automation/rules/cron-preview`,
says when an expression would next fire before any rule keeps it.

![Trying a cron schedule in a time zone: the page says when it would run next](assets/automation/a-3-schedule.webp)

Write the rule first; it starts disabled. Enabling it is the moment ReleaseFlow
checks that the deliveries can be made: the project and every audience belong to
your Organization, the language is one your Organization writes notes in, a
GitHub Release action's project has exactly one connected GitHub source, the deployment can
carry the action out at all, and the configuration and secret are usable. A rule
that is refused says which of those failed.

![The rules table with one rule marked as delivering a retired audience; another rule's call path is covered](assets/automation/a-12-rule-marked.webp)

## Actions

Eight kinds of action exist:

| Action | What it needs | What it does |
| --- | --- | --- |
| GitHub Release | The project's own connected GitHub source and its access token | Publishes the note as the release of the version's tag, marking the body so a repeat knows its own work |
| Slack | An incoming webhook URL, which is the action's secret | Posts the note to the channel in Slack's own mrkdwn, up to 39,000 characters |
| Email | `RELEASEFLOW_AUTOMATION_EMAIL_FROM` and an SMTP server | Sends the note to between 1 and 100 addresses |
| Public changelog | Nothing | Publishes the note on your own changelog page and RSS feed |
| Notion | The parent page's id and an integration token | Files the note as a child page titled `Release <version>`, up to 450,000 bytes |
| Confluence | A Cloud site, the account's email, a numeric space id, an optional parent page, and an API token | Creates a page titled `Release <version>` in that space, up to 2,000,000 bytes |
| Microsoft Teams | The Workflows callback URL, which is the action's secret | Posts the note as plain text into the chat or channel the flow targets, up to 28 KiB of request |
| Zendesk | A subdomain, an OAuth client ID and secret, a numeric section, and an optional user segment | Publishes the note as a Help Center article in the action's language, up to 1,000,000 bytes |

![A rule that runs when a release is published, with nine actions in order; the Atlassian site and the Notion page are covered](assets/automation/a-2-rule-editor.webp)

A Slack webhook URL must name an origin the deployment allows —
`hooks.slack.com` or `hooks.slack-gov.com` unless `RELEASEFLOW_SLACK_ALLOWED_HOSTS`
says otherwise — and is checked again before every delivery. A Confluence site is
checked the same way, against the shape rather than a list: it must be exactly one
label beneath `atlassian.net` over HTTPS, with nothing after the host. A Notion
page id is the 32 hexadecimal characters Notion shows, with or without dashes. A
Microsoft Teams callback must be the HTTPS Workflows URL the flow displays — one
label beneath `environment.api.powerplatform.com`, the Workflows trigger path, and
its own `sig` signature — and a Zendesk subdomain is one label, not a URL, so the
only help centre an action can reach is its own. A
Confluence page carries an HTML comment naming the run that wrote it; nothing
reads it back, so a delivery Notion or Confluence never confirmed stays unknown
until a person says a second page is acceptable; see also
[what a Notion page shows](#what-a-notion-page-shows). A secret is
write-only: once stored, no response, page, or log ever repeats it, and leaving
the field empty while editing keeps the one already there.

![The GitHub Release a rule wrote from the contributor note](assets/automation/a-4-github-release.webp)

![The email a rule sent with the published note](assets/automation/a-4-email.webp)

![The Slack message a rule posted for the release](assets/automation/a-5-slack.webp)

![The Notion page a rule created for the release](assets/automation/a-5-notion.webp)

![The Confluence page a rule created for the release](assets/automation/a-5-confluence.webp)

### What a Notion page shows

A Notion page holds the note's text, with these differences:

- **The release's name is only in the page's title.** The heading ReleaseFlow writes at the top
  of a note, such as "Release 1.4.0", is left out. When it creates a page, Notion also drops any
  other `#` heading on the note's first line. To show a heading of your own there, start it with
  `##`.
- **`<` and `$` show as written.** Notion would read `<file>` as its own tag and `$…$` as math, so
  ReleaseFlow escapes both outside code. A Notion tag you put in a template on purpose shows as
  text too.
- **An image inside a line of text becomes a link** with the image's alt text. An image on its own,
  with a blank line before and after it, stays an image.
- **Notion adds links of its own, and ReleaseFlow removes them.** Notion turns names such as
  `README.md`, `cli.properties`, or `localhost` into links to a site of that name, which may belong
  to anybody. ReleaseFlow removes them shortly after it has written the page; see
  [the links Notion adds](#the-links-notion-adds). An address written in full, such as
  `http://localhost:8090`, keeps its link.

### The links Notion adds

After a Notion delivery or correction succeeds, ReleaseFlow reads the page and removes the links that
Notion added and the note doesn't have. This happens once no other delivery is waiting, and only when
the note holds a name that Notion may link. The delivery stays **Succeeded** whatever comes of it, and
the run says how it went:

| The run says | `linkCleanup.status` | What it means |
| --- | --- | --- |
| Waiting to be removed | `PENDING`, `RUNNING` | The page is written; the links are next |
| Removed 3 links, or nothing | `CLEAN` | No link that Notion added is left. Nothing is shown when Notion added none |
| 2 links are still on the page, or some may be | `LINKS_REMAIN` | See the reason below |
| A later correction wrote this page again | `SUPERSEDED` | The correction's own line says what became of the links |

| `linkCleanup.reason` | Why links stay |
| --- | --- |
| `notion_links_read_denied` | Notion refused to show the page: check the token and the integration's **Read content** capability |
| `notion_links_update_denied` | Notion refused to change the page: check the integration's **Update content** capability |
| `notion_links_page_changed` | Somebody else edited the page last, or it is gone, in the trash, archived, or no longer shared. ReleaseFlow leaves the whole page alone |
| `notion_links_other_block` | The link is in a block ReleaseFlow doesn't change, such as an image's caption, or in text that isn't the note's |
| `notion_links_limit_reached` | The page needed more than 40 calls or one minute |
| `notion_links_unanswered` | Notion didn't answer, or asked ReleaseFlow to wait too long |
| `notion_links_refused` | Notion refused a change, or kept the link |
| `notion_links_step_stopped` | ReleaseFlow stopped before it finished |
| `notion_links_page_unknown` | The delivery recorded no link to a page |

ReleaseFlow repairs paragraphs, headings, list items, to-dos, quotes, and table rows.

Nothing is tried again by itself, but the next correction of the page removes its links anew. You can
also remove them in Notion yourself. That makes you the page's last editor, though, and ReleaseFlow
then refuses to correct the page (`notion_page_edited`). To keep Notion from linking a name at all,
write it as code in the note, between backticks. A correction's reason shows as typed, backticks
included, so that doesn't work there.

Pages delivered before 1.6.0 keep the links they have until they are corrected.

## A rule another system calls

Saving a rule that runs when another system calls it gives it a path and a
256-bit secret, both shown once. **Rotate secret** replaces the secret and keeps
the path; the old secret stops working at once.

![The secret of a rule another system calls, shown once after Rotate secret; covered here](assets/automation/a-6-webhook-secret.webp)

A call is a `POST` to that path with `{"releaseId": "…"}` and three headers:

| Header | What it holds |
| --- | --- |
| `X-ReleaseFlow-Timestamp` | Seconds since the epoch, within five minutes of now |
| `X-ReleaseFlow-Delivery` | A UUID, repeated on a retry so nothing is delivered twice |
| `X-ReleaseFlow-Signature-256` | `sha256=` and the hex HMAC-SHA256 below |

The signature covers the timestamp, the delivery, the uppercase method, the
request path, and the hex SHA-256 of the body, each on its own line:

```bash
BODY='{"releaseId":"<release>"}'
TS=$(date +%s)
DELIVERY=$(uuidgen)
PATH_='/webhooks/automation/<webhook>'
DIGEST=$(printf '%s' "$BODY" | openssl dgst -sha256 -hex | cut -d' ' -f2)
SIGNATURE=$(printf '%s\n%s\nPOST\n%s\n%s' "$TS" "$DELIVERY" "$PATH_" "$DIGEST" \
  | openssl dgst -sha256 -hmac "$SECRET" -hex | cut -d' ' -f2)
curl -X POST "http://localhost:8080$PATH_" \
  -H "X-ReleaseFlow-Timestamp: $TS" \
  -H "X-ReleaseFlow-Delivery: $DELIVERY" \
  -H "X-ReleaseFlow-Signature-256: sha256=$SIGNATURE" \
  -H 'Content-Type: application/json' -d "$BODY"
```

The answer is `202` with `{"runId", "status", "statusPath"}`. A signed `GET` of
that `statusPath` says how the run ended. The Organization is the rule's, never
the body's. A body over 64 KiB is `413`; an unknown path, a rule that is turned
off, a moment more than five minutes out, and a wrong signature are all `401`.

The [approved release page](release-notes.md#before-publishing) lists the actions an enabled
publication rule would skip or fail on its note check, with a reason for each audience and
language, and the actions after a failure in the same rule, which the run never reaches. A rule enabled for an active audience stays enabled if the audience retires.
A rule can also name an audience or language added after approval, for which the release has
no note. Publication checks the readiness of the notes written at approval. The preview covers
publication rules only. Manual, scheduled, reminder, and signed-call rules are assessed
when their actions run.

## Runs

Publishing a release records that it happened and nothing more, so a rule nobody
can carry out never holds up a release. Within a second the worker creates one
run per matching rule and walks its actions in order. The run history shows each
delivery and how it ended. The first action that fails stops the ones behind it,
and **Run again** repeats only that one. An action whose outcome nobody could
confirm — a connection that dropped after the request went out, or a worker that
stopped for five minutes — is recorded as unknown and never sent again on its
own; repeating it asks you to confirm the delivery may happen twice. An action whose
request provably never went out — the destination refused the connection, its host did not
resolve, the connection timed out opening, or the TLS handshake failed; for email, a mail
server that could not be connected to — fails as `destination_unreachable` instead: nothing
can have arrived, so **Run again** sends it without asking. A Zendesk help centre that cannot
be reached fails this way at its token request; any other failure of that request is
`zendesk_auth_rejected` or `zendesk_auth_unavailable`. Every call connects within half
of `RELEASEFLOW_AUTOMATION_TIMEOUT` and answers within all of it, email included. **Cancel**
lets the action already on its way record its result and stops the rest. It is offered only
while an action is still pending or on its way; on a run with nothing left, a cancel through the
API, or from a page opened earlier, answers with the run exactly as it was and changes nothing.

An action for an audience that has been [retired](release-notes.md#retiring-an-audience)
is **skipped** with `audience_retired` before it calls anything: nothing is sent for it,
the actions behind it still run, and a run whose other actions succeed succeeds. The run
history marks the action **Skipped** and says why, and the Automation page marks a rule
that still delivers a retired audience. Enabling such a rule is refused with
`409 automation_audience_retired`; point the action at an active audience, or bring the
audience back, first. An action's status through the API is `PENDING`, `RUNNING`,
`SUCCEEDED`, `FAILED`, `UNKNOWN`, `CANCELLED`, or `SKIPPED`.

An action whose note has nothing for its audience is **skipped** too, with
`nothing_for_audience`: no change the release includes concerns that audience, so its note
holds only the title, the release summary, and the line saying nothing in the release
concerns it. Nothing is sent, so no public changelog entry, page, article, or message says
only that, and the rest of the run goes on as for a retired audience. It is decided when
the action runs, for every trigger, from the release's changes by the same rule that
chooses a note's changes (see
[Release Notes](release-notes.md#what-each-audience-reads)), never from the note's text.
The checks come in this order: a retired audience is skipped with `audience_retired`; an
action with no ready note fails with `release_note_missing`; a note a person edited, or
one whose latest revision a person wrote by hand, is delivered as written, whatever its
changes say; and only then is a note with nothing for its audience skipped. To deliver such a note on purpose, edit it before publishing.
Enabling a rule is never refused for it, because a rule outlives every release.

The changes are read as they are when the action runs, so a published note and its skip
can disagree. If a review clears a change's breaking flag after publication, or the AI is
asked for a narrative it lacked, a change the note lists may no longer concern the
audience, and running the rule again skips a note that has something to say. The other
way round, a note that says nothing concerns its audience is delivered once one of its
changes does. Rendering the note again
([Correcting a published note](release-notes.md#correcting-a-published-note)) brings its
text back in line with its changes, so the skip and the note agree again. See
[ADR-0035's amendment](adr/0035-evidence-bound-notes-and-audience-relevance.md#amendment-2026-11-19-an-action-whose-note-has-nothing-for-its-audience).

![A rule's run for a release, Succeeded: ten deliveries in order, the sixth an Email Skipped with audience_retired and the sentence that nothing was sent and the actions after it still ran](assets/automation/a-11-skipped-action.webp)

![A rule's run for a release, Succeeded: nine deliveries in order; Slack, Email, Confluence and Microsoft Teams Skipped with nothing_for_audience and the sentence that nothing in the release concerns their audience, so nothing was sent and the actions after it still ran; GitHub Release, the public changelog, Notion and Zendesk Succeeded](assets/automation/a-13-skipped-nothing-for-audience.webp)

![A run whose GitHub Release action failed with github_release_conflict: the actions behind it are pending, with Run again and Cancel](assets/automation/a-7-run-failed.webp)

A GitHub Release action borrows the project's GitHub source, so it depends on that
source staying connected. A run records the repository of the project's one connected
GitHub source, or, when none is connected, of its one
[disconnected](sources.md#disconnect-a-source) one. When the recorded repository's
source is disconnected, the action fails as `github_source_disconnected` before calling
anything, and **Run again** succeeds once the same repository is reconnected. Without a
single repository to record, it fails as `github_source_missing`. Disconnecting never
disables a rule: the confirmation page lists the enabled rules it leaves without a token,
and the Automation page marks each one **No GitHub source connected** until the project
has one again.

![A run whose outcome is unknown: the Zendesk action marked Outcome unknown, the warning that it may deliver twice, and Run again as the only button](assets/automation/a-8-run-unknown.webp)

## Delivering a correction

A [corrected note](release-notes.md#correcting-a-published-note) reaches nothing until a
person delivers it: saving a revision sends nothing, and publication, a schedule, a reminder,
or a signed call never start a correction
([ADR-0046](adr/0046-correcting-a-published-note.md#amendment-2026-11-21-the-correction-run)).
An administrator opens **Deliver a correction** on a rule, or **Deliver the correction** beside a
destination the release page marks **Behind**, and chooses a published release. The release page
shows that link only where the form offers the destination; anywhere else it gives the form's
reason, and beside a Zendesk delivery it says **Correct it in Zendesk**, linked to the article,
with the download of the latest revision. The form lists every action of the rule:

- **Offered as a correction:** it delivered this release, and the note has a later revision
  than that delivery carried. The line says which revision it delivers and which the destination
  holds. Public changelog, GitHub Release, Confluence, and Notion actions are picked, since a
  correction replaces the text people read there; Slack, Microsoft Teams, and email actions are offered but not picked,
  since each correction there is one more message.
- **Offered as a first delivery:** every run of it for this release was skipped, so it never
  received the note
  ([ADR-0046, amended 2026-12-13](adr/0046-correcting-a-published-note.md#amendment-2026-12-13-slice-b-and-a-first-delivery-from-the-correction-form)).
  It gets the latest revision as a publication would deliver it, with no reason and no
  "Corrected" subject, and is never picked by default.
- **Not offered**, with the first reason that holds, in this order: its audience is retired;
  Zendesk keeps the article it published, so correct it there by hand; nobody knows whether its
  last delivery arrived, so settle that run first; a delivery of it has not finished; it was only
  skipped and nothing in the release concerns its audience, so it would be skipped again; it
  never delivered the release; its last delivery recorded no link to a page, so nothing says which
  page to correct; its last delivery wrote a page on another Confluence site than the action's, so
  correct that page there by hand; or it already holds the latest revision. An action that never ran
  for the release, such as one added to the rule afterwards, is delivered through a rule run by
  hand that holds it. One whose run failed can be run again, which delivers the revision that run
  carried; a correction is offered after it.

Settling an unknown delivery to Slack, Teams, or email by running it again sends the revision
that run carried, a second time if the first arrived; a newer revision follows in a correction
of its own.

The **reason** is what every picked correction shows under "Corrected on"; a first delivery
shows none. It starts as the reasons of the revisions the picked corrections have not received;
edit it to say what readers will see change. It is at most 500 characters, in the note's
language, and the corrections of one run are in one language: deliver each language in a
correction of its own. A first delivery in another language may share the run.

![R1's Deliver a correction form for v1.6.0: GitHub Release, Notion and Confluence picked, Slack, email and Microsoft Teams ticked too, the public changelog and Zendesk not offered, and the reason written](assets/automation/a-14-deliver-a-correction.webp)

What each destination receives:

| Destination | A correction |
| --- | --- |
| Public changelog | A revision appended to the entry; see [A corrected entry](#a-corrected-entry). |
| Confluence | A new version of the page the delivery recorded: the line "Corrected on 13 December 2026: {reason}" and the note, with the reason and `releaseflow-action:{run}` as the version message, so the page's history says who changed it and why. Its title stays. |
| Notion | The content of the page the delivery created, replaced in place: the line "Corrected on 13 December 2026: {reason}" and the note. Its title and place stay, and Notion's page history keeps the earlier text. |
| GitHub Release | The release of the version's tag, edited in place: its body becomes the line "Corrected on 13 December 2026: {reason}", the note, and the marker of the delivery that created the release, so every later correction finds the same release. Its tag, name, and assets stay. |
| Slack, Microsoft Teams, email | One new message: "Corrected: Release 1.4.0", the line "Corrected on 13 December 2026: {reason}", then the note. The subject and the line are in the note's language, and the day is the one the run was created, in UTC. A message cannot be edited or taken back, so the earlier one stays. |

![ReleaseFlow's correction in Slack: a new message "Corrected: Release v1.6.0" with the reason, then the operator note with the completed upgrade step](assets/automation/a-20-correction-messages.webp)

The run is a **Correction** in the run history, with its reason and who asked for it, and each
action says "Correction: revision 3, replaces revision 1" or "First delivery of revision 3". It
holds only the picked actions, in the rule's order, and otherwise runs as any other run: the
first action that does not succeed stops those behind it, an unknown outcome is repeated only
when a person confirms, and an action whose audience was retired meanwhile is skipped with
`audience_retired`. A correction is never skipped with `nothing_for_audience`: it replaces what
a destination already holds, and skipping it would leave text the note no longer says. A first
delivery is, as any delivery is.

![The correction run of R1 Announce on v1.6.0: started by dbvault Lead with its reason, succeeded, six deliveries each marked "Correction: revision 2, replaces revision 1"](assets/automation/a-15-correction-run.webp)

### Correcting a GitHub Release

A GitHub Release correction reads the release of the version's tag first, and writes only over
the body the corrected delivery sent
([ADR-0046, amended 2026-12-13](adr/0046-correcting-a-published-note.md#1-what-each-destination-receives)).
ReleaseFlow records the SHA-256 of every body a GitHub Release action sends, so it knows that
body again; GitHub keeps a body byte for byte, and only its line endings are read as `\n`. Nothing
is written, and the action fails, when:

- the tag has no release, or the release became a draft: `github_release_missing`;
- the body lacks the marker of the delivery that created the release, so it is somebody else's:
  `github_release_conflict`;
- the body is not what the corrected delivery sent, because a person edited it on GitHub:
  `github_release_edited`. Correct that release on GitHub by hand; ReleaseFlow never writes over
  a person's edit;
- reading the release failed: `github_unavailable`, or `github_rejected` when GitHub refused the
  token; or GitHub refused the edit itself (`github_rejected`; a `404` is
  `github_release_missing`).

A failed correction can be run again, which starts from the read. An edit whose outcome nobody
heard, a `5xx` or a connection lost after it was sent, is unknown, as any delivery is; running it
again with the duplicate confirmed reads the release first, and a body it already sent means the
edit landed, so it succeeds without editing twice. Editing a release takes the same token
permission as creating one, so a token that publishes releases also corrects them. A delivery
from before ReleaseFlow recorded these hashes was the release's first, and its body is rebuilt
from the note it carried and its marker.

![The v1.6.0 GitHub Release edited in place: the line "Corrected on 24 December 2026" with the reason, then the note's revision 2 with the completed upgrade step; tag and assets as before](assets/automation/a-17-correction-github.webp)

### Correcting a Confluence page

A Confluence correction reads the page the corrected delivery recorded, with
`GET /wiki/api/v2/pages/{id}?body-format=storage`, and writes its next version only over the
version ReleaseFlow last wrote: version 1 of a page the first delivery created, or a version
whose message names the corrected delivery
([ADR-0046, amended 2026-12-13](adr/0046-correcting-a-published-note.md#1-what-each-destination-receives)).
It names the next version number, so Confluence refuses it with `409` if anybody saved a version
in between. Nothing is written, and the action fails, when:

- the page is gone, or is not current (in the trash, or archived), somebody saved a version
  ReleaseFlow did not write, or Confluence answered `409`: `confluence_page_edited`. Correct the
  page in Confluence by hand; ReleaseFlow never writes over a person's version;
- reading the page failed: `correction_read_failed`, or `confluence_rejected` when Confluence
  refused the token; or Confluence refused the new version (`confluence_rejected`);
- the delivery it corrects recorded no link to a page: `correction_target_unknown`; or a page on
  another site than the action's: `correction_target_other_site`. Either fails before any call.
  Such a delivery is not offered in the first place (`TARGET_UNKNOWN` or `OTHER_SITE`): the offer
  reads the recorded link exactly as the run does. A run takes the action's configuration when it
  is created, so editing the site afterwards does not change where that run writes; the run still
  reads the link again before calling anything. The site is compared as an origin, so writing it
  again in another case or with a trailing slash keeps it the same site.

A failed correction can be run again, which reads the page again. A version whose outcome nobody
heard is unknown; running it again with the duplicate confirmed reads first, and a current
version whose message names this run means the write landed, so nothing is written twice.

A scoped API token also needs `read:page:confluence` to correct a page, where creating one needs
only `write:page:confluence`. With a classic token, the account must still be allowed to view and
edit the page, which a page restriction can refuse. Enabling a rule does not check either: a
missing permission fails the correction as `confluence_rejected`, with nothing written.

![The database administrators' Confluence page after the correction: the line "Corrected on 24 December 2026" with the reason, then the note with the added sentence about cli.properties and DBVAULT_URL](assets/automation/a-18-correction-confluence.webp)

### Correcting a Notion page

A Notion correction reads the page the corrected delivery created, with `GET /v1/pages/{id}`, and
replaces its content with `PATCH /v1/pages/{id}/markdown` (`replace_content`) only while the
integration is still the page's last editor
([ADR-0046, amended 2026-12-13](adr/0046-correcting-a-published-note.md#1-what-each-destination-receives)).
The page's ID is the 32 hexadecimal digits at the end of the link the delivery recorded, which is
the link Notion answered with: `https://www.notion.so/…` for a page made before Notion moved its
links in 2026, `https://app.notion.com/p/…` since; both are found. The reason is escaped so that
Notion's markdown shows it as written, and its line breaks become spaces. The note is written as in
a delivery; see [what a Notion page shows](#what-a-notion-page-shows). The correction is written
for Notion-Version `2026-03-11`, the version ReleaseFlow pins. If Notion saves it but warns that it
changed or ignored something, the log names the warnings' codes and the action still succeeds.
Nothing is written, and the action fails, when:

- the page is gone or no longer shared with the integration (Notion answers both with `404`), in
  the trash, or archived, or anybody but the integration edited it last: `notion_page_edited`.
  Correct the page in Notion by hand; ReleaseFlow never writes over a person's edit made before
  its read;
- reading the page failed: `correction_read_failed`, or `notion_rejected` when Notion refused the
  token; or Notion refused the replacement (`notion_rejected`);
- the content is over Notion's request limit of 500 KB, or would make more than 5,000 blocks:
  `notion_content_too_large`, before any call;
- the delivery it corrects recorded no link to a page: `correction_target_unknown`, before any
  call. Such a delivery is not offered in the first place (`TARGET_UNKNOWN`): the offer reads the
  recorded link exactly as the run does.

Notion has no version number to name in the replacement, so unlike Confluence nothing refuses an
edit a person makes between ReleaseFlow's read and its write, a window of about one request; the
replacement then wins, and Notion's page history keeps the person's text. A failed correction can
be run again, which reads the page again. A replacement whose outcome nobody heard (a `5xx`, which
Notion says may still have saved it, or a connection lost after it was sent) is unknown; running
it again with the duplicate confirmed reads first and, while the integration is still the last
editor, replaces the content again. Notion cannot tell which call wrote the page, so that second
replacement is made even when the first landed; it writes the same content, and the page's
history shows two edits.

Correcting a page needs the integration's **Read content** and **Update content** capabilities,
besides **Insert content**, and the page must still be shared with it. Enabling a rule does not
check them: a missing capability fails the correction as `notion_rejected`, with nothing written.

A correction waits while ReleaseFlow is still removing
[the links Notion added](#the-links-notion-adds) to that page, at most a minute, or five when
ReleaseFlow stopped in the middle.

![The contributors' Notion page with its content replaced by the correction: the line "Corrected on 24 December 2026", then revision 2; Activity shows it was edited and created by the ReleaseFlow integration](assets/automation/a-19-correction-notion.webp)

## REST

REST clients do the same thing, sending the session cookie and the signed-in session's
CSRF token with every write. Sign in as [REST API](api.md#sessions-and-csrf) shows, which
sets `BASE`, `JAR`, and `TOKEN`:

```bash
# BASE, JAR, and TOKEN as set in REST API → Sessions and CSRF
curl -s -b "$JAR" -H "X-CSRF-TOKEN: $TOKEN" -H 'Content-Type: application/json' \
  -d '{"name":"Announce","triggerType":"RELEASE_PUBLISHED","projectId":"<project>",
       "actions":[{"actionType":"SLACK","audienceId":"<audience>","language":"en",
                   "secret":"https://hooks.slack.com/services/T0/B0/secret"}]}' \
  "$BASE/api/automation/rules"
curl -s -b "$JAR" -H "X-CSRF-TOKEN: $TOKEN" -X POST "$BASE/api/automation/rules/<rule>/enable"
curl -s -b "$JAR" -H "X-CSRF-TOKEN: $TOKEN" -H 'Content-Type: application/json' \
  -d '{"releaseId":"<release>","requestId":"<uuid you choose>"}' \
  "$BASE/api/automation/rules/<rule>/execute"
curl -s -b "$JAR" "$BASE/api/automation/runs?page=0&size=20"
curl -s -b "$JAR" -H "X-CSRF-TOKEN: $TOKEN" -H 'Content-Type: application/json' \
  -d '{"confirmUnknown":true}' "$BASE/api/automation/runs/<run>/retry"
```

Every endpoint, all of them for administrators only:

```text
GET    /api/automation/rules
POST   /api/automation/rules                                   (201; a webhook rule's path and secret are in this response only)
GET    /api/automation/rules/{ruleId}
PUT    /api/automation/rules/{ruleId}                          (an empty secret keeps the stored one)
DELETE /api/automation/rules/{ruleId}                          (archives it)
POST   /api/automation/rules/{ruleId}/enable
POST   /api/automation/rules/{ruleId}/disable
POST   /api/automation/rules/{ruleId}/execute                  {"releaseId", "requestId"} (202)
GET    /api/automation/rules/{ruleId}/corrections?releaseId=   (what a correction could deliver)
POST   /api/automation/rules/{ruleId}/corrections              {"releaseId", "requestId", "ruleActionIds", "reason"} (202)
POST   /api/automation/rules/{ruleId}/webhook-secret/rotate    (the new secret, once)
POST   /api/automation/rules/cron-preview                      {"cronExpression", "cronTimeZone"}
GET    /api/automation/runs?page=0&size=20
GET    /api/automation/runs/{runId}
POST   /api/automation/runs/{runId}/retry                      {"confirmUnknown"}
POST   /api/automation/runs/{runId}/cancel
```

A rule is `{"name", "triggerType", "projectId", "releaseId", "cronExpression",
"cronTimeZone", "daysBefore", "actions"}`, with only the fields its trigger uses. An
action is `{"actionType", "audienceId", "language", "secret"}` plus its own fields:
`recipients` for email, `parentPageId` for Notion, `siteUrl`, `email`, `spaceId`, and
`parentPageId` for Confluence, and `subdomain`, `clientId`, `sectionId`, and
`userSegmentId` for Zendesk. When a rule is edited, an action that already exists also
sends its `id`; only then does an empty `secret` keep the stored one, and an action sent
without its `id` is a new action that needs its secret again.

`POST /{id}/execute` answers `202` with the run. The request ID is yours to
choose and is the promise that a repeat is the same run rather than a second
delivery. `DELETE /api/automation/rules/{id}` archives a rule, which cancels the
runs it had not finished and frees its name. `GET /api/automation/runs` answers
`{"items", "page", "size", "total"}`, with `size` between 1 and 100. Each of a run's
actions has `noteRevision`, the revision of its note it carried
([ADR-0046](adr/0046-correcting-a-published-note.md)), or `null` when it carried no note;
a run made before revisions existed carried revision `1`. A Notion action also has `linkCleanup`,
`{"status", "removed", "remaining", "reason", "completedAt"}`, or `null` when its note names nothing
that Notion may link; see [the links Notion adds](#the-links-notion-adds). `remaining` is `null` when
none is left, or when nobody knows how many are. `removed` is `null` until the step has ended, and
when nobody knows how far it got.

`GET /{id}/corrections?releaseId=` answers `{"ruleId", "releaseId", "releaseVersion", "items",
"suggestedReason"}`. Each item is `{"ruleActionId", "position", "actionType", "audienceName",
"language", "kind", "unavailable", "picked", "carriedRevision", "latestRevision"}`, where
`kind` is `CORRECTION` or `FIRST_DELIVERY` for an offered action and `null` otherwise, and
`unavailable` is `null` for an offered action, or `AUDIENCE_RETIRED`, `NOT_SUPPORTED`,
`UNKNOWN`, `IN_PROGRESS`, `NOTHING_FOR_AUDIENCE`, `NEVER_DELIVERED`, `TARGET_UNKNOWN`,
`OTHER_SITE`, or `NOTHING_NEWER`. `POST /{id}/corrections` answers `202` with the run, whose `triggerType` is
`CORRECTION` and whose `reason` is the one given; the request ID makes a repeat the same run,
as `execute`'s does. Each action of a correction run has `kind`, `CORRECTION` or
`FIRST_DELIVERY`, and `null` on any other run; a correction also has `correctsRevision`, the
revision the delivery it replaces had carried, which is `null` on anything else. A rule's
`triggerType` can never be `CORRECTION`.

A public changelog action's refusal is `public_changelog_conflict`, recorded on the
action rather than returned to anybody; see [Public changelog](#public-changelog).
Likewise, an action whose release has no ready note for its audience and language fails
as `release_note_missing` when the worker reaches it; the release is published either way.
An action whose destination could not be reached fails as `destination_unreachable`, and
retrying its run needs no `confirmUnknown` ([Runs](#runs)).
A skipped action is `SKIPPED` with its reason in `errorCode`, `audience_retired` or
`nothing_for_audience` ([Runs](#runs)); a skip is not a refusal and has no Problem
Details.

Refusals carry a stable code:

| Status | Codes |
| --- | --- |
| `404` | `automation_rule_not_found`, `automation_run_not_found` — also for a rule or run of another Organization, never `403`, and for an archived rule: `GET`, `PUT`, enable, disable, and `DELETE` of one all answer `404 automation_rule_not_found` |
| `409` | `automation_rule_name_taken`, `automation_rule_unavailable`, `automation_github_source_missing`, `automation_email_not_configured`, `automation_run_not_retryable`, `automation_unknown_needs_confirmation`, `automation_release_not_published`, `automation_scheduled_action_unsupported`, `automation_webhook_rule_required`, `automation_audience_retired`, `automation_correction_not_offered` (its detail names the action and why) |
| `400`, rule | `automation_action_required`, `automation_project_not_found`, `automation_audience_not_found`, `automation_language_not_configured`, `automation_secret_not_allowed`, `automation_request_id_required`, `automation_trigger_invalid`, `invalid_automation_run_page` |
| `400`, correction | `automation_correction_action_unknown`, `automation_correction_languages_mixed`, and a validation failure for a missing or over-long `reason` or no `ruleActionIds`; a disabled rule, or one for another project, is `409 automation_rule_unavailable` |
| `400`, schedule | `automation_cron_invalid`, `automation_cron_time_zone_invalid`, `automation_cron_no_occurrence`, `automation_cron_release_required`, `automation_reminder_days_invalid` |
| `400`, Slack and email | `automation_slack_webhook_required`, `automation_slack_webhook_invalid`, `automation_email_recipients_required`, `automation_email_recipient_invalid` |
| `400`, Notion and Confluence | `automation_notion_parent_required`, `automation_notion_parent_invalid`, `automation_notion_token_required`, `automation_confluence_site_required`, `automation_confluence_site_invalid`, `automation_confluence_email_required`, `automation_confluence_email_invalid`, `automation_confluence_space_required`, `automation_confluence_space_invalid`, `automation_confluence_parent_invalid`, `automation_confluence_token_required` |
| `400`, Teams and Zendesk | `automation_teams_webhook_required`, `automation_teams_webhook_invalid`, `automation_zendesk_subdomain_required`, `automation_zendesk_subdomain_invalid`, `automation_zendesk_client_id_required`, `automation_zendesk_client_secret_required`, `automation_zendesk_section_required`, `automation_zendesk_section_invalid`, `automation_zendesk_user_segment_invalid` |

The signed webhook paths take no session, and refuse with `webhook_signature_invalid`
(`401`), `webhook_payload_too_large` (`413`), or `webhook_payload_malformed` (`400`). See
[ADR-0020](adr/0020-automation-rules-and-runs.md) and
[ADR-0021](adr/0021-scheduled-and-signed-automation-triggers.md).

## Public changelog

A rule with a **Public changelog** action publishes the note on pages ReleaseFlow
serves itself, for people who have no account:

| Address | What it is |
| --- | --- |
| `/changelog/{slug}` | The Organization's release notes, newest first, cached for five minutes |
| `/changelog/{slug}/releases/{entry}` | One note at its latest revision, permanent, cached for five minutes with an ETag |
| `/changelog/{slug}/releases/{entry}/revisions/{n}` | A revision a correction replaced, cached for a day and never indexed |
| `/changelog/{slug}/rss.xml` | RSS 2.0 with the 50 newest items: notes, and corrections of them |

The `{slug}` is your Organization's address: one DNS label, made from its name when you
register. The **Public changelog** card on the Projects page shows it and lets an
administrator change it — which moves the changelog, so links already shared stop
working. `GET`/`PUT /api/organization/slug` does the same thing, and answers
`400 organization_slug_invalid` or `409 organization_slug_taken`.

An entry is a snapshot: the Organization's name, the project, the version, the audience,
and the note as they read when it was published. Nothing edits or removes it afterwards,
not even direct SQL; a correction is a revision beside it (see
[A corrected entry](#a-corrected-entry)). Publishing the same note again is free — the action finds its own
entry and succeeds — while a rule that would publish *different* words for a release,
audience, and language that are already public fails as
`public_changelog_conflict` rather than rewriting what somebody may have read. A
public changelog action takes no secret and no configuration, and cannot be used by a
rule that fires on a schedule.

![A public changelog entry, read signed out](assets/automation/a-10-changelog-entry.webp)

A release published for one audience in several languages, by one action per language,
is one card on `/changelog/{slug}`: it opens on the language published first, and lists
every language as a link named in its own language, such as *English* and *Tiếng Việt*,
with `hreflang` and `lang`, and marked **Corrected** when that entry has a correction. An
entry's own page names its language and does not list the other languages. The page
around a note follows the reader's interface language, so `<html lang>` is that language
and the note itself carries the entry's. An entry's `ETag` names its entry, its revision,
that interface language, and the build that serves it, such as `"{entry}-1-en-9ce1462536ce"`:
a reader who switches language gets the page in the new one rather than `304` for the old, and
after a deployment every reader gets the page again once, since its template or stylesheet may
have changed. The build is a short hash of ReleaseFlow's version and commit, so the tag does not
say which version a deployment runs.

![A public changelog read signed out: one card per release, with a link for each language](assets/automation/a-9-public-changelog.webp)

Set `RELEASEFLOW_PUBLIC_BASE_URL` to the address this deployment is reached at (default
`http://localhost:8080`); every public link — the canonical URL, the RSS items, the
address a run reports — is built from it and never from a request's `Host` header.

Setting `RELEASEFLOW_PUBLIC_CHANGELOG_BASE_DOMAIN` additionally serves each Organization
at `https://{slug}.{that domain}/`, with `/releases/{entry}`,
`/releases/{entry}/revisions/{n}`, and `/rss.xml` beneath it.
Only GET is routed that way, only for exactly one label beneath the domain, and wildcard
DNS and TLS are yours to provision. Leave it empty and changelogs answer by path only.

### A corrected entry

A published note can be corrected with a new revision
([ADR-0046](adr/0046-correcting-a-published-note.md); see
[Correcting a published note](release-notes.md#correcting-a-published-note)). Only a correction run appends one to a
public entry, and the entry itself never changes: the corrected text, the reason the
correction run gave, and the time are a revision beside it, and revision 1 is the entry as it
was published. See [Delivering a correction](#delivering-a-correction).

- **Delivering it.** A correction appends the next revision to the entry its rule's last
  delivery made. The same revision delivered twice, or a retry of an action that already
  wrote its revision, is the revision already there. An entry already showing this revision in
  other words, or a later one, fails as `public_changelog_conflict`, so readers never get older
  text. Any other run that meets a corrected entry is compared with its latest revision: the
  same words are that entry, and different ones fail as `public_changelog_conflict`.

- **The entry's address shows the latest revision**, under a line in the entry's own
  language, such as *Corrected on 15 November 2026: {reason}* or *Đã sửa vào ngày 15
  tháng 11 năm 2026: {reason}*, dated in UTC as the published date is. Below the note,
  **Earlier revisions** links to each one it replaced. It is cached as `public,
  max-age=300`, so a correction reaches a reader within five minutes, with an `ETag` of
  `"{entry}-{revision}-{language}-{build}"`.
- **An earlier revision** answers at `…/releases/{entry}/revisions/{n}` for every `n` below
  the latest. It says which revision replaced it and when, never which is the latest now,
  so it never changes: `public, max-age=86400, immutable`. It asks search engines not to
  index it, with `<meta name="robots" content="noindex">` and `X-Robots-Tag: noindex`, so a
  search finds the entry. Any other number, including the latest, one too large to count,
  or one written with a leading zero, is `404` with no public caching: it may become a
  revision after the next correction.
- **The feed gains one item per correction**, with *(corrected)* in its title, the entry
  as its link, the correction's time as its `pubDate`, and a description that starts with
  the correction line. Its `guid` is `{entry address}#revision-{n}` with
  `isPermaLink="false"`. The item the entry was published with stays as it was: RSS 2.0
  cannot say an item changed, and a reader that has seen a `guid` does not show it again.
- **The reason is a person's text**, and it is shown as text: escaped on the page, and
  escaped once into the description's HTML, which the feed encodes as it encodes every
  description.
- **Neither page names the person** who asked for the correction.

![A corrected public changelog entry: the Vietnamese correction line with the run's reason above revision 3 ("dbvault-cli", "Endpoint"), and a link to revision 1 as published](assets/automation/a-16-corrected-entry.webp)
