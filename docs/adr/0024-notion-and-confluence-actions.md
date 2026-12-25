# ADR-0024: Notion and Confluence actions

- Status: Accepted
- Date: 2026-09-21
- Amended: 2026-12-24, for the Markdown Notion is sent; see
  [the amendment](#amendment-2026-12-24-notion-flavored-markdown-v2)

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
