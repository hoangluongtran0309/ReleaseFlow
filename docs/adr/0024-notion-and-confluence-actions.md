# ADR-0024: Notion and Confluence actions

- Status: Accepted
- Date: 2026-09-21
- Amended: 2026-12-24, for the Markdown Notion is sent; see
  [the amendment](#amendment-2026-12-24-notion-flavored-markdown-v2)
- Amended: 2026-12-31, for the links Notion adds; see
  [the amendment](#amendment-2026-12-31-the-links-notion-adds)

## Context

[ADR-0020](0020-automation-rules-and-runs.md) settled what an Action is: an ordered step
of a rule, with its own configuration, its own secret, and exactly one executor that
knows how to carry it out. [ADR-0022](0022-public-changelog.md) added a fourth kind
without changing any of that.

Teams that keep their documentation in a wiki want the release note to arrive there as a
page, not as a message that scrolls away. Notion and Confluence Cloud are the two such
destinations the old project supported, and they are the last two Actions of the
automation milestone.

Both write something that stays, which makes them unlike Slack and email in the way that
matters most: a delivery nobody could confirm cannot simply be tried again.

## Decision

- **Two more `ActionType` values, and nothing else new.** `NOTION` and `CONFLUENCE` are
  ordinary Actions: the same run, ordering, claim, retry, and cancellation as every
  other. `V25` widens the two `action_type` CHECK constraints and adds no table and no
  column. What each one needs is written into the `configuration` object an Action
  already carries, and its credential into the secret columns already there — bound, as
  ADR-0020 decided, to the Action's own id *and its type*, so a Notion token can never be
  read back as a Confluence one.
- **Notion is a host the deployment names; Confluence is an address the Action carries.**
  That difference decides how each is guarded. Notion has one API, so
  `releaseflow.automation.notion.api-base-url` is deployment configuration and no request
  ever chooses where a page is written. A Confluence site is chosen per Action, so
  `ConfluenceSite` requires exactly one label beneath `atlassian.net` over HTTPS with no
  credentials, port, path, query, or fragment — and checks it again before every
  delivery, so a row that changed in the database cannot redirect a release note. Neither
  client follows a redirect, and a `3xx` is recorded as a refusal rather than a delivery:
  nothing was written wherever it pointed.
  `releaseflow.automation.confluence.api-base-url` exists only so a local stand-in can
  answer; the site is still validated, and every link ReleaseFlow records is built from
  the site itself, never from the stand-in.
- **The Notion API version is pinned by configuration, next to the body it belongs to.**
  Notion versions its API by date and the shape of a page depends on which version is
  asked. `releaseflow.automation.notion.version` pins one and the executor sends the
  Markdown the pinned version accepts, so moving to another version is a deployment
  change made together with a code change, never a silent drift.
- **Confluence is sent the HTML the application already trusts.** `MarkdownHtml.render`
  escapes raw HTML, sanitizes link targets, and turns images into plain links; that
  output is the `storage` body. A release note is written by people and may quote
  anything, so nothing hand-rolls an escape here.
- **A size limit is a local decision, taken before the network.** 450,000 bytes for
  Notion and 2,000,000 for Confluence, measured on what would actually be sent. A note
  too large fails as itself rather than as whatever the provider says about a request it
  refused to read.
- **4xx is `FAILED`, 5xx and a broken connection are `UNKNOWN`.** A refusal is a decision
  the provider made and repeating it changes nothing. Anything else may have created the
  page before the answer was lost, so it becomes the state only a person may clear —
  ADR-0020's confirmation of a possible duplicate.
- **The page carries a marker, and nothing reads it back.**
  `<!-- releaseflow-action:{actionRunId} -->` says which run wrote a page, which is worth
  having when somebody is deciding whether a repeat is safe. It is not idempotency: the
  GitHub Release Action can reconcile because a tag is unique, while Confluence will
  happily hold two pages with one title, and finding a previous page would mean a search
  whose own failure modes are new. The honest answer is the `UNKNOWN` state, not a guess.
- **Neither may be fired by a schedule.** The existing rule stands unchanged: a rule
  ReleaseFlow sets off itself may only tell people something. A cron rule would file the
  same page again every cycle, and a reminder works on a release that is not published.

## Consequences

- Both Actions can leave a page behind that ReleaseFlow will never clean up or find
  again. That is the cost of not searching before writing, and it is why a retry after an
  unknown outcome still asks a person to confirm the duplicate.
- The Notion body is tied to one pinned API version. A deployment that moves to another
  version and keeps the old body will see `FAILED` deliveries with a stable error code
  rather than half-written pages.
- Confluence Cloud only. Data Center and OAuth have a different address shape and a
  different credential lifecycle, and neither is in this slice.
- A fifth and sixth way of holding provider configuration did not appear: both fit in the
  Action's existing configuration object, which is now carrying four keys for Confluence.
  A seventh destination with more than that is the point at which a typed, per-type
  configuration would earn its place.

## Amendment, 2026-12-24: Notion-flavored Markdown v2

ReleaseFlow's two Notion writes, a delivery and a correction
([ADR-0046](0046-correcting-a-published-note.md)), named no Markdown version. On the pinned
`2026-03-11` that means `v1`, which Notion has deprecated and
[plans to retire on every version](https://developers.notion.com/page/changelog). On `2026-12-01`
the same body is read as `v2`.

A trial on a real workspace, with a published note, settled what `v2` needs:

- `v2` refused the whole page, with a `400`, for one `<file>` in the note's text: it is one of
  Notion's own tags. With each `<` escaped, the note's text, nesting, links, and code all arrived.
- The correction line, as it is escaped today, reads as written.
- On a create, Notion drops a leading `# Release …` heading. Under a correction line it keeps it,
  so the page shows the release's name twice. `v1` does the same.

**Decision**

- **Both writes send `markdown_version` `v2`.** The body then means the same whichever version the
  deployment pins. The pin stays `2026-03-11`, which accepts it; moving it is a separate step.
- **In text, each `<` and each `$` is escaped**, for Notion only. `v2` reads `$…$` as math, and its
  tag names include words notes use as placeholders, such as `file`, `page`, `database`, `date`,
  `folder`, `image`, and `table`. Every `<` is escaped, not only a known tag's, so a tag Notion adds
  later can't refuse a page. Code, autolinks, and link targets aren't text and stay as written, and
  what is already escaped is unchanged. The note is parsed as CommonMark to tell them apart.
- **This is needed although the digest escapes raw HTML.** Since 1.0.1 it escapes it in summaries,
  narratives, and headlines. Four kinds of text still arrive as written: a note a person edited
  before publication, a correction written by hand, the literal text of an audience's template or
  footer, and a note rendered before 1.0.1.
- **A template that uses a Notion tag on purpose shows it as text.** A template is written once for
  every destination, and a Notion tag means nothing to the others.
- **An image inside a line becomes a link with its alt text**, or its address when it has none;
  inside a link it becomes the alt text alone. `v2` refuses the page otherwise. An image alone
  between blank lines is a block, and stays an image.
- **The heading ReleaseFlow wrote is left out**, in English or Vietnamese, because the page's title
  names the release. It is recognised by comparing the first line with what ReleaseFlow writes for
  that version. Any other first line is a person's and is sent; Notion drops a leading
  `#` heading by itself when it creates a page, a person's included, as a check on a real
  workspace showed.
- **The codes of `v2`'s warnings are logged, never their messages**, which may quote the note. Only
  a correction's answer has them, and they don't change its outcome.
- **The limits stay.** `v2` documents the same 5,000 blocks and 500 KB. They are measured on the
  text as sent, escapes included.

**Not decided here:** Notion turns names such as `README.md` or `localhost` into links whatever
escapes surround them. No Markdown prevents it but a code span, so the guide says so, and #238
decides the rest.

## Amendment, 2026-12-31: the links Notion adds

Notion turns names in a page's text into links the note doesn't have: `README.md`,
`cli.properties`, `localhost`, a bare host name. `.md` and `.properties` are real top-level domains,
so a file name in a published note can lead to a site anybody may register (#238).

A trial on a real workspace (2026-12-24) found that `v2` adds them whatever escapes surround the
name, that one block sent again without the link stays plain and nothing else on the page moves, and
that a correction can bring a removed link back. Notion's changelog and its `v2` reference, read
again on 2026-12-31, offer no way to turn them off.

**Decision: after a Notion delivery or correction has succeeded, the worker removes the links Notion
added, in a step of its own.** The page is still written as Markdown, in one call.

- **The delivery stays as it ended.** The step starts after the outcome is recorded, with no
  transaction open, and its own outcome is recorded beside it (`V49`). A step that fails, or whose
  worker stops, leaves a `SUCCEEDED` delivery: a failed action could be run again, and that would
  create a second page.
- **Deliveries go first.** The worker takes the step only when no delivery can be claimed, so a
  release's messages and emails don't wait behind it. One that becomes due while a step is under way
  waits for that step, at most a minute.
- **A note that names nothing Notion may link costs no call.** The Markdown that was sent, the
  correction line included, is read for `localhost` and for words joined by dots whose last has two
  letters or more, outside code, the note's links, and addresses written in full. This finds more
  than Notion links, such as `build.gradle`. That costs a few reads, where a list of top-level
  domains would go out of date.
- **A link is Notion's when its address is `http://` and the text itself**, letter case and a final
  `/` aside, and the note has no such link of its own in that block. An address written in full keeps
  its link: it leads where it says.
- **It reads only where such a link can be**: the page's blocks, and those under a block whose part of
  the note has such a name below it. Below a block the step doesn't repair, such as a callout, it
  always reads, because the note can't say what is there; only a child page or a child database is
  left unread, since what is in it belongs to another page. A block is sent again as it was read,
  with its formatting and the note's own links, and without Notion's.
- **A `default` colour is left out.** The API reads `default` for text nobody chose a colour for, but
  keeps one that is sent as a colour somebody chose, and code then loses its red. A run's
  `annotations.color` is therefore sent only when it is another colour.
- **It repairs paragraphs, headings, bulleted and numbered list items, to-dos, quotes, and table
  rows.** Notion's API replaces a table row's cells as a whole, so the row is sent with all of them.
  Any other block keeps its link, an image's caption for one, and so does a block whose text isn't
  the note's, or that holds a mention or an equation. The result then says that links remain.
- **Somebody else's edit ends the step for the whole page.** A correction trusts the page's last
  editor to tell whether a person changed it
  ([ADR-0046](0046-correcting-a-published-note.md#amendment-2026-12-13-slice-b-and-a-first-delivery-from-the-correction-form)),
  so one more write here would hide that person's edit, and the next correction would write over it.
  The page is read right before every write, and a block a person edited last ends the step too. An
  edit between that read and the write goes unseen, the same window of one request a correction has.
- **At most 40 calls and one minute**, for a delivery and a correction alike. Each call has
  `RELEASEFLOW_AUTOMATION_TIMEOUT`, but never more than 10 seconds, and none starts that could end
  after the minute. When Notion answers `429` and says how long to wait, the step waits once, if the
  time allows, and reads the page again before it writes. A read answered `529` is treated the same.
  A write that may have landed is never sent again.
- **A step and a correction never write one page at once.** A correction waits for a step under way,
  and a step isn't taken while a correction is running. A step whose worker stopped is closed after
  the same five minutes as a delivery, as `notion_links_step_stopped`, so it holds a correction up no
  longer than that. Both sides lock the page's deliveries and look again before they claim it.
- **A correction doesn't wait for a step that hasn't started**, because it writes the whole page
  again. Once it has succeeded, that step is dropped, as `SUPERSEDED`. If it fails, the step still has
  its page.
- **The run says what happened**, on the Automation page and in the API: how many links were removed,
  how many are left, or that some may be, and why. It also warns that removing them by hand makes that
  person the page's last editor, so ReleaseFlow then refuses to correct the page.

**What it needs.** Reading and changing blocks takes the integration's **Read content** and **Update
content** capabilities, as a correction does. Without them the page is delivered as before, the links
stay, and the run names the capability.

**Not decided here**

- A button to try again. The next correction tries again by itself.
- Pages already in Notion are not touched. A correction of one is cleaned up like any other.
- An e-mail address. Notion makes it a `mailto:` link, which leads where it says, so it stays.

**A trial of the step on a real workspace, 2026-12-31 and 2027-01-01**, found that:

- the links are gone in Notion's app, and what is under a repaired item stays;
- after a person's edit, the step wrote nothing;
- a GitHub alert becomes a plain quote with `[!NOTE]` as text, not a callout, and the step repairs it;
- an e-mail address becomes a `mailto:` link, which the step leaves alone;
- code in a repaired block took the colour of plain text, which only the app shows. The step had sent
  `default` back as it read it. The same block sent again without it turned red again, hence the rule
  above, and with that rule the code in another repaired quote stayed red;
- a correction kept every block whose text was the same. In the first trial the one block that had
  been repaired got its link back; in this one none of eight did, and the trials don't say why. So the
  step also reads the page after a correction, and removes what it finds.

**Tests.** They run against a stand-in that keeps a page's blocks, adds links as the first trial saw
Notion do, and tells a colour that was sent from one that wasn't. In it, a correction brings every
link back, which is the harder case.
