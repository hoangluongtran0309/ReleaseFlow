# ReleaseFlow Contributor Guide

## Current state

ReleaseFlow currently implements the bootstrap, Organization administrator, Project
plus GitHub configuration, signed GitHub merged-pull-request intake,
deterministic classification with the Change Inbox, automatic AI
classification with neutral summaries and an Organization output language,
human review, release review lifecycle, Release Note publication, security change and
note structure,
changed-file review, audience release note, category catalog, review
signal, Project sensitive path, multilingual release note, integration
source, GitLab source, Linear source, Jira source, automation, automation
trigger, public changelog, wiki page action, chat and help centre action,
deployment observability, UI localization, parity UI, licence, release
automation, quickstart, documentation site, change exclusion, Project
context, translation glossary, linked context and folding, source lifecycle and
health, member management, audience retirement, review history, foreign word, and term check slices: one
Spring Boot application, PostgreSQL/Flyway V1-V50,
administrator
registration, member
invitations with administrator and member roles, session
authentication, tenant-scoped Projects with one or more GitHub repository,
GitLab project, Linear team, or Jira Cloud project sources, per-source encrypted
webhook secrets for the sources that are delivered to, a resumable 90-day history import for the providers that keep
one, webhook endpoints that record normalized merged pull requests, merged merge
requests, and completed issues idempotently once the source's own secret proves
the delivery, scheduled Jira polls, Jira and Linear issues linked to the code changes
that mention them and read again when a release's review is requested, suggestions
to fold a tracker change into the code change of the same release and a reviewer's own
fold into the code change they choose, a mark on a tracker change whose work already shipped,
write-only access tokens, a durable
`SKIP LOCKED` worker that asks each provider for what it can add, outside
transactions,
rule-based classification against a per-Organization category catalog with
mandatory review for breaking, Unknown, and sensitive-file changes, a
per-Project Change Inbox, optional automatic AI
classification (OpenAI, Anthropic, or DeepSeek) that the rules always override,
recorded human review of any change, releases that move from draft through a
per-change review and approval to publication (several per Project, with a
planned release time), administrator-managed audiences with Mustache templates
and AI narratives, one release note per audience and language written at
approval, translated by an optional DeepL queue, and frozen at publication,
administrator-written automation rules that deliver a published note to a GitHub
Release, a Slack channel, a list of addresses, a Notion page, a Confluence Cloud
space, a Microsoft Teams chat, or a Zendesk help centre through a durable run its
worker
walks one action at a time, fired by a publication, a person, a cron schedule in
an IANA time zone, the approach of a planned release, or another system's signed
call, a public changelog of immutable entries with an RSS feed that anybody may read,
REST/UI paths, and Testcontainers tests. A private management port with four
finite-cardinality metrics, a non-root container image, a Docker Compose demo
stack with Prometheus and Grafana, a quickstart bundle every release attaches, a
documentation site GitHub Pages publishes from `main`, and
GitHub Actions security and test gates are also in place. Every page, form message, and error explanation is written in
English or Vietnamese, chosen per person, and a Playwright suite drives the whole
application in a browser at two sizes and both themes, failing on any
accessibility violation Axe can see.
Sources can be disconnected, reconnected under their own ID, and have their webhook
secret rotated, and each one's health shows where people look. Administrators change
members' roles and remove members, and a changed member's sessions stop. An audience
can be retired, so it gets no note, narrative, or translation, and brought back.
The decisions behind all of it are the ADRs in `docs/adr/`, indexed in
`docs/adr/README.md`. Read `README.md`, `docs/architecture.md`,
`docs/implementation-status.md`, and the guide in `docs/` for the capability before
changing behavior.

## Working rules

- Implement one complete vertical slice at a time and stop for review.
- Keep code in one Maven module and package it by product capability. There is no
  open-core/enterprise split and none is coming (ADR-0029); the whole repository is
  Apache-2.0, and `LICENSE` and `NOTICE` ship inside the JAR.
- Add a dependency only when the current slice uses it.
- Keep REST and Thymeleaf controllers on the same application behavior.
- Build pages from the Layout Dialect layouts with Tailwind and DaisyUI classes.
  Use Alpine.js only for presentation behavior; forms stay server-rendered.
  Never interpolate server data into Alpine expressions, and never leave wording
  in JavaScript: a label comes from a `data-` attribute the template rendered.
- Every word a person reads comes from `messages/ui.properties` and its
  translations. A new page, message, or failure adds its key to both.
- A new or changed page keeps the browser suite green, accessibility included.
  Run it with `npm run e2e`; it needs `.env` and Docker.
- Do not add an interface, event, worker, provider abstraction, or deployment
  component for a future use case.
- Keep developer documentation in English and aligned with runnable code.
- The guides in `docs/` are also the documentation site in `website/`, read in
  place: no front matter or MDX the GitHub view does not need, and a new guide is
  placed in `website/sidebars.js`. A documentation change keeps
  `npm --prefix website run build` green, which fails on any broken link, and a
  guide's Vietnamese translation under `website/i18n/vi/` changes in the same pull
  request.
- Update `CHANGELOG.md`, the guide in `docs/` that describes the behavior
  (`docs/api.md` and `docs/configuration.md` for a new endpoint, error code, or
  variable), architecture, and implementation status in the same change as
  behavior; `README.md` only when its summary changes.
- Follow the branch and Conventional Commit rules in `CONTRIBUTING.md`.
- Never claim that a tag, release, image, or artifact exists until it does.

## Product invariants for future slices

- Tenant identity comes from authenticated or cryptographically verified
  identity, never a submitted tenant field.
- Breaking changes require human review, and so do security changes.
- Security is a flag beside the category, never a category. Rules set it only from a
  security label or a CVE identifier; the AI never clears a security flag that a rule or
  a person set; only a recorded human review confirms or clears one. A change that is
  breaking and security is listed once, under breaking changes, marked as security.
- External and AI failures become explicit unknown/review states.
- Network I/O does not run inside database transactions.
- Credentials never appear in source, logs, examples, or later API responses.
- Invitation tokens are shown once and stored only as SHA-256 hashes.
- An account is one membership. A member's row is never deleted: removal keeps its name
  and email, clears its password, and frees the address, so a person invited back is a new
  member and their old records keep the name recorded then. An Organization always keeps
  an administrator: a role change or removal locks the Organization row before counting,
  and a deferred trigger refuses any commit that leaves none.
- Every authenticated request checks its member's `session_version` and removal, so a
  role change or removal ends every session on its next request. Form sign-in is the only
  way to act as a member; a new way (a token, remember-me, a long-lived endpoint) goes
  through the same check. A role change or removal revokes the pending invitations of a
  person who loses the right to invite.
- Access tokens are write-only: only administrators set them, the provider
  confirms them first, and no response, page, or log ever contains one.
- A GitLab instance is an HTTP or HTTPS origin the deployment allowlists, with
  no credentials, query, or fragment; the allowlist is checked again before every
  call and a redirect is never followed. A diff GitLab collapsed, truncated, or
  called too large makes the whole file list unavailable, never short.
- A Jira site is an HTTPS `atlassian.net` host with no port, credentials, query,
  or fragment, checked again before every call; a redirect is never followed and
  confirms nothing. `RELEASEFLOW_JIRA_API_BASE_URL` is deployment configuration
  for local stand-ins, never something a request can set.
- A provider that mints its own webhook secret gets it pasted in and never
  echoed; ReleaseFlow generates one only where it can. A Linear delivery is
  proven by its delivery header, a stamp within a minute, its workspace, and a
  signature over the raw body.
- Review triggers only add a need for review; only a recorded human review
  clears it. Missing, refused, or incomplete changed-file lists force review. A
  source that cannot report files at all is not a failed fetch: it falls back to
  the keyword scan of the change's own title and description, and only a match
  forces review.
- A change's linked issues are evidence only. They never settle a change, and a
  lookup that could not read the commits or an issue it found adds
  `LINKED_CONTEXT_UNAVAILABLE` rather than being ignored. Commit messages are
  read only to find issue keys and are never stored or sent to the AI.
- A key counts in a head branch when `-`, `/`, `_`, or the end follows it, and in a
  description or commit when a tracker's own key is followed by `-` and a lowercase
  word; in a title or target branch, a key followed by a hyphen names nothing. Only a
  Project tracker's own key is searched for, at most ten per tracker. A Linear team's
  key is read once and kept; one that cannot be read adds
  `LINKED_CONTEXT_UNAVAILABLE`, and an issue of another team is never linked.
- Requesting review queues one read of the release's linked issues; it runs outside
  transactions with bounded retries, and an issue it could not read keeps its recorded
  status. A note shows a linked issue's status only when its category is done or a
  person accepted that very status; an open or unknown one is empty, never guessed.
  An acceptance of a status other than the last one read is refused. Neither the read
  nor an open issue ever blocks approval or publication.
- A folding suggestion is evidence only, computed from a stored linked key or a
  confirmed duplicate and never from a provider call. Nothing is folded, merged, or
  deleted without a person's decision, each suggestion is decided once, every fold takes a
  reason, a reject as well as an exclude, and excluding the tracker change takes an
  administrator. A reviewer may fold a tracker change into a code change of the release
  they choose (evidence `CHOSEN`), with the same guarantees, never into a pair they
  dismissed; there is one acceptance per release and tracker change. A fold never loses a
  flag: the code change takes the tracker change's breaking and security flags, as a
  recorded review naming the folded change that the fold announced, and an issue it adds is
  read as of review like the others. A reject recorded before `V43` keeps no reason, and is
  never given one.
- A tracker change's shipped work is evidence only, read from stored rows: a published
  code change holding its key from its own tracker, or a confirmed duplicate. It never
  removes, excludes, or blocks anything; **Add all available** leaves such a change out only
  when no code change of the release, or among those added, holds it, and names it.
- Every review of a change is one `change_reviews` row, written by
  `ChangeReviewService.review`, the only way to review, in the change's transaction after it
  locks the change; no row is ever updated or deleted. The change's own review columns always
  equal its latest row, which `changes_review_in_history` checks at commit, and only
  `Change.review` writes them. A review recorded before `V45` is one
  `RECORDED_BEFORE_HISTORY` row, and its origin is never guessed. Nothing deletes a change or
  a member with history; a transaction that locks more than one change takes them in
  ascending ID after the release (ADR-0048).
- A `PROCESSING` change cannot be reviewed, sent to AI, or released.
- A release's changes are chosen while it is a draft; during review a change
  can only be rejected, which removes it. A release is approved only when every
  change has a decision, and published only from `APPROVED`. A decision reviews
  the change itself through `ChangeReviewService`.
- Background work uses its own job table, short claim and result
  transactions, and `FOR UPDATE SKIP LOCKED`; retries stay bounded.
- Work nobody asked for is still a job row. A poll is scheduled from its
  source's own `next_poll_at`, never from a request, and carries no requester.
  Its cursor moves only when a poll completes, so a failure never skips an issue.
- A change is identified by its source and the source's ID for it. Webhooks and
  imports record changes only through `ChangeIntake`, so neither duplicates the
  other, and one import per source runs at a time. A delivery ID is recorded only
  when the provider named one; an imported change never has one.
- Integration source ciphertexts are bound to the source's ID and to its
  repository for GitHub, or its type and external key (GitLab project path, Linear
  team, Jira project key) for the others; never rewrite
  those columns, or existing secrets stop decrypting. They are mapped not updatable, and
  a different repository is a different source, never an edited one.
- A source is never deleted: its changes point at it. Disconnecting destroys its webhook
  identity, secret, token, and schedule in one transaction and keeps everything else; its
  path then answers exactly like an unknown one and records nothing, and nothing else
  borrows it. Reconnecting reuses its ID and never changes what it is, so intake keeps
  recognising its changes; a Project that holds a key disconnected reconnects it rather
  than connecting it again.
- A rotated webhook secret keeps the path and stops the old secret at once; there is no
  overlap. ReleaseFlow generates the secret only where the provider accepts one, and a
  secret the provider made is pasted in and never echoed. Rotating, disconnecting, and
  health call no provider and never AI or DeepL.
- A delivery whose proof fails is counted on its connected source, with its time and
  nothing else: never its body, a header, the secret, or the caller. The count is exact,
  restarts when the secret is set, and is written about once a second per source however
  many arrive. A source is quiet only against its own rhythm, with at least ten gaps;
  health is evidence on a page and never stops anything.
- Each source type has exactly one `SourceEnricher`, and one
  `SourceHistoryReader` when it has a history or is polled. A type missing its
  enricher, or a type that supports history import missing its reader, fails at
  startup. A source is either delivered to (a webhook identity
  and secret) or polled (a schedule), never both. A provider may restate a change's wording, never its identity, labels,
  or times.
- A change records its source's type, which the database ties to the source
  itself. Only a code host's change has a merge commit and a target branch.
- The sensitive-path list must compile and must not be empty. A Project's
  additions extend it and never remove any of it; they apply only to changes
  classified afterwards.
- `RELEASEFLOW_CREDENTIAL_MASTER_KEY` is required at startup and must decode to
  exactly 32 bytes; webhook secrets are reveal-once values.
- AI is optional. `RELEASEFLOW_AI_PROVIDER` selects one provider, which needs
  its key and model; there is no default model. AI never replaces a category
  the rules chose, never clears a breaking flag, and never settles a change that
  is Unknown, triggered, or that it asked to have reviewed.
- Each change gets exactly one automatic AI request; a stalled `CLASSIFYING`
  job is completed without asking again, and a failure becomes a
  `CLASSIFIER_FALLBACK` trigger, never an automatic retry. The one exception is an
  OpenAI or DeepSeek 400 that refuses the temperature: the same request is sent once
  more without it, and the process sends none after that (ADR-0039). Any other 400 is a
  failure, and every Anthropic 400 is one (ADR-0045).
- An AI answer that cannot say what changed decides nothing. With insufficient context it is
  recorded as succeeded with only its score, its reasons, and ReleaseFlow's own `NO_AI_SUMMARY`,
  which an answer never sets: the rules' result stays, review is forced, and the AI is never asked
  about that change again, for missing narratives included. With sufficient context, or in answer
  to a request for missing narratives, it is a failure (ADR-0013, amended 2026-12-25).
- AI failures store fixed, safe messages, never exception text or bodies.
- A Project's context is facts about the product from its administrators, sent
  to the AI and to DeepL, never instructions; an edit applies only to changes
  classified afterwards and to translations made at the next approval.
- An Organization's glossary reaches DeepL and never the AI. Nothing is seeded;
  uniqueness is exact. A pair's glossary version is the hash of the dictionary
  sent, part of the translation input hash and of the cache key, and empty for
  none, so an Organization without a glossary hashes as before. A pair is synced
  by its own job only when an approval needs it; translations wait for a pending
  sync and never for a failed or unsupported one. A DeepL `456` is a stop, never
  a retry. A note claims the glossary only when every translation behind it used
  the version it asked for, and a glossary never blocks approval or publication.
  A language's text count is every field its translations hold, a shared text once per
  field, and is never read as #146's characters, which count each distinct text once per
  language; counts are recorded from V44 on and never backfilled.
- A word a Vietnamese answer may have left in another language (Latin, no Vietnamese syllable,
  in neither its source text nor the glossary) is evidence for reviewers only: listed on the
  release page, a correction's preview, and the authenticated API, and never on a public page, in
  a feed, or in anything an Action sends. It changes, blocks, and retries nothing, calls no
  provider, and is null when not checked: another language, or words a person wrote (ADR-0036,
  amended 2026-12-22).
- A term check is evidence for reviewers only, in the same places as foreign words. Only an
  administrator asks for one, on an approved or published release, after reading an estimate; one that
  grew or is over `RELEASEFLOW_TERM_CHECK_MAX_INPUT_TOKENS` is refused before anything is sent. It is
  one request, never repeated on its own, and sends only the texts the notes print, with their
  translations. A text is left out only when its note does not hold it and its template would not print
  it, and every text left out is named with its reason. A term is kept only with two forms in two cited
  texts that hold them, words stored as the texts write them, and it changes, blocks, and adds to the
  glossary nothing. Its link to the glossary carries the check's ID and two positions, never words,
  looked up within the administrator's Organization; only a person's save adds the entry. It may take
  five minutes, or `RELEASEFLOW_AI_TIMEOUT` when that is longer; classification keeps that setting. The
  page and the API keep a language's newest result until a newer check succeeds (ADR-0049, amended
  2027-01-01 and 2027-01-02).
- An answer into Vietnamese or a non-Latin script that comes back in its source
  language is never stored or cached as translated: it is translated once more
  without the glossary, and fails if it comes back so again.
- A translation keeps its source's placeholders (`<backup-id>`), lowercase hyphenated
  identifiers (`dbvault-cli`), and dotted names (`cli.properties`) as written: when a
  job succeeds, and whenever its output is read, a token that differs from the source in
  letter case alone, and matches it unambiguously, gets the source's form back, and
  nothing else changes. The guard judges DeepL's raw answer first, the cache keeps that
  raw answer, a finished job's row is never rewritten, and no request, input hash, text
  hash, or cache key changes. A lost placeholder is logged, never retried or failed.
  Letter case is restored before code spans, a plain word's never is, and a span DeepL
  adds around text the source writes stays (ADR-0040, amended 2026-12-26).
- An AI answer is never rejected over its migration kind: a kind that does not
  match its step is corrected and adds `MIGRATION_KIND_MISMATCH`. A step whose
  writer named no kind is `UNSPECIFIED`, and nothing presents it as required. An
  AI step that only says nothing needs doing, or that no step is given, is dropped, and its kind
  is `none`; a step that says more than that none is given keeps every word.
- An AI narrative quotes the passage it rests on: at most 30 words, copied, never translated, and
  looked for in what was sent, ignoring white space, letter case, Markdown marks, and the shape of
  quotation marks, dashes, and ellipses. One that isn't there adds `NARRATIVE_EVIDENCE_MISSING`, which
  settles nothing and can't catch a wrong conclusion beside a right quotation. The passage belongs to
  the AI's words: a person's edit removes it from the narrative it changes, a narrative recorded
  before it has none and raises nothing, and one asked for later says so beside itself and never
  touches the change's triggers. It is for reviewers only, like `leftOut` (ADR-0035, amended
  2026-12-31).
- With too little evidence, the prompt asks for a restated title, review, and `brief`, never `none`,
  and a lack of evidence alone is not breaking (ADR-0013 and ADR-0035, amended 2026-12-31). Every
  classification request limits its answer to 16,000 tokens (ADR-0049, amended 2026-12-31).
- A change with a title of fewer than three words reaches a note only with a
  summary a person wrote, or one the AI wrote from a description of at least ten
  words whose context it did not find insufficient; approval waits otherwise.
- A dependency update's quoted upstream notes never reach the AI; it is breaking
  only when its own words say so, and the prompt says that only to a dependency
  update. "If unsure, it is breaking and needs review" is the first breaking rule. The AI judges
  both flags by what existed before the change: a new feature's own limits don't make it breaking, nor does
  its own protection make it a security change (ADR-0037, amended 2027-01-02). An AI limitation about the input itself, or
  one that only states the change's scope, is dropped, and so is a remark in a limitation,
  headline, or body that no step is given, by whole clause, keeping the rest of its sentence;
  these filters read the answer and never change the request. Every OpenAI and DeepSeek classification
  request uses the same temperature, set by `RELEASEFLOW_AI_TEMPERATURE`, `0` by default
  (ADR-0038), until a model refuses it (ADR-0039).
- An AI narrative's closing sentence is left out only when it is the last of at least two and
  only says nothing needs doing; one that says more, or "manual", "immediate", or "at this
  stage", stays, and nothing is left out of a breaking change, one with a migration step, a
  headline, a limitation, or a person's words. The sentence is kept beside the narrative for
  reviewers and never sent to the AI or DeepL or published. The rule was measured on gpt-4.1
  and gpt-6-luna; any other model is measured before it is relied on (ADR-0035, amended 2026-12-23).
- Anthropic requests follow the SDK's API version, `2026-10-21`, and carry no
  `temperature`, `top_p`, or `top_k` whatever `RELEASEFLOW_AI_TEMPERATURE` says; the
  setting is still checked at startup, and ReleaseFlow sets no version of its own. A
  stub test pins the version and the `Authorization: Bearer` key, so an SDK release that
  moves either is a decision of its own (ADR-0045).
- Applied Flyway migrations are immutable; add the next version for schema changes.
- Published Release Notes are immutable snapshots. A correction is a new revision, only ever
  inserted, with a reason, written by an administrator (ADR-0046); revision 1 is the note as
  published. Rendering a note again calls no provider: each translated text is read from the
  cache under the job the release was published with and repaired, a note a person wrote or a
  retired audience's note is corrected by hand only, and a rendered revision is saved only
  with the hash of the preview a person read. A note whose latest revision a person wrote is
  delivered as written.
- Translating a published note again reads each text the note uses under today's Project
  context and glossary, and sends DeepL only the texts with no answer there, through the queue,
  after an administrator confirmed the characters they cost; a count that grew is refused. It
  never writes a note, a language the note lacks, or a revision on its own: a finished
  translation changes nothing until a person saves the preview, and a preview with a missing
  text is never saved as translated. It makes no AI request.
- A correction run is started only by a person. Each of its action runs is a correction, naming
  the delivery it replaces, or a first delivery, naming none, decided when the run is created
  and never at run time. A first delivery goes only to an action whose runs for the release were
  all skipped, is delivered as at publication, skips as any delivery does, and shows no reason;
  a correction is never skipped for having nothing to say. A message destination's correction
  is a new message and never repeats unless a person confirms the duplicate. The release page
  offers a correction only where the correction form does, asking the same code.
- Categories come from the Organization's catalog, and a change keeps a
  snapshot of its category. A category the AI proposes is never added to the
  catalog without an administrator's decision, and a change that takes it still
  needs a person's review. The Unknown system category is never archived.
- Context sufficiency and possible duplicates are review evidence only: they add
  triggers but never settle, merge, or remove a change. Context is assessed only
  from an AI answer, and a duplicate decision is recorded once.
- An Organization always has at least one audience. Rendering a release note
  never calls AI, and rendering its footer never calls the network: the compare and
  release links come from the Project's one code host as stored, each version used as
  its tag name exactly as written; notes are written at approval from a snapshot of each
  audience's template and footer and are frozen at publication.
- An Organization always has at least one active audience: retiring locks the
  Organization's audience rows before counting, and a deferred trigger refuses any commit
  that leaves none. A retired audience is never asked of the AI, written a note, previewed,
  or translated, and nothing it has is deleted: its templates, narratives, and published
  notes stay, and an approved release keeps the note it already has. A person's summary
  edit never erases a retired audience's narrative. With nothing retired, every brief,
  translation text, and note is exactly what it was.
- A brought-back audience's note includes every change, under its neutral headline when it
  has no narrative. Its missing narratives are asked of the AI only when a person asks, in
  one request with the change's own evidence and only the missing audiences, and the answer
  adds only those narratives; the cost shown first is computed without sending anything.
- A relevance only leaves a change out of an audience's note when it is `none`
  and the change is not breaking: a breaking change is in every note, and a
  change with no narrative for the audience is included. An audience nothing
  concerns still gets its note, and counts describe what a note shows. A
  relevance is never translated, and one a person chose is never replaced by
  the AI.
- A migration step never depends on the relevance: the shipped templates print it outside
  `{{^brief}}`, the end-user one only when it is required or conditional, and a new audience's
  starter prints every kind. A migration replaces a template only where it is exactly a preset's
  shipped text, never a custom audience's or an edited one (ADR-0035, amended 2026-12-25).
- A summary or narrative written by a person is never replaced by the AI, and a
  note a person edited never follows its template again.
- Approval never calls a translation provider: it only records translation
  jobs, which the worker runs after commit. A release is published only when
  every note is ready, and translation retries stay bounded.
- Tenant-owned repository lookups include both resource ID and the current
  principal's Organization ID.
- An administrator-only write is refused to a member twice: by its URL rule in
  `SecurityConfiguration`, and in its own service, first, by
  `ReleaseFlowPrincipal.requireAdministrator()`. Such a service method takes the principal,
  never a bare Organization ID. A new administrator path keeps both checks, and a member
  refused by the service gets exactly what the URL rule gives. Reads may rely on the URL
  rule alone.
- A rule ReleaseFlow sets off itself may only tell people something: a cron or
  reminder rule takes only the actions that leave nothing behind — Slack, email,
  and Microsoft Teams. A cron rule repeats one
  published release and takes that release's project. Its next firing is booked
  from the present, never from the occurrence just handled, so downtime owes one
  catch-up run. A rule that is disabled or archived has no booking and is never
  claimed. A reminder answers the planned time less its notice, and that moment
  is its identity, so rescheduling a release earns one more reminder and
  rescanning earns none.
- A call from outside is proven by a signature over its timestamp, delivery,
  method, path, and body digest, keyed by the rule's own secret, inside a bounded
  clock skew and a body limit checked before any rule is looked up. The
  Organization comes from the rule; a body names only a release. Every refusal
  looks the same. A webhook secret is bound to its rule and path, shown once, and
  rotating it keeps the path and stops the old secret at once.
- CSRF protection is never disabled. A path that proves itself by signature is
  listed as a scoped exemption, a path that relies on a cookie never is, and
  anything else under `/webhooks/**` is denied rather than reachable by default.
  The only other exemption is the Actuator endpoints on the private management
  port, which carry no cookie and allow nothing but `GET`.
- An Organization's public address is one DNS label, unique across the deployment and
  checked on the server. A public changelog entry is an immutable snapshot made only by
  an Action from a published note; the same note published again is that entry, and
  different words for a publication that exists are refused, never written over. Public
  reading is anonymous, creates no session, and takes its Organization from the slug in
  the path; a `Host` only chooses which slug to look up. Every absolute public link
  comes from deployment configuration, never from a request.
- Publishing a release records that it happened and nothing else. Automation runs
  are created after that transaction commits, from the outbox row the publication
  left, so no rule can hold up or undo a release. A rule with nothing to deliver
  becomes a failed action, never a refused publication.
- A delivery cannot be repeated safely. An action whose outcome nobody could
  confirm is recorded as unknown, never retried on its own, and repeated only when
  a person confirms the duplicate. A request that provably never left is a
  failure, not unknown: only a `ConnectException`, `HttpConnectTimeoutException`,
  or `SSLHandshakeException` as the exception's own cause, or a mail server never
  connected to, and never while `jdk.httpclient.enableAllMethodRetry` is set. A
  connection gets half the call's timeout, so a connect timeout can be told apart.
  The first action of a run that does not succeed stops the ones behind it, and a
  retry resets only that action.
- An action for a retired audience is `SKIPPED` with `audience_retired` before it calls
  anything; a skipped action stops nothing and records no delivery metric, and a run
  whose actions all succeeded or were skipped succeeds. Enabling a rule that delivers a
  retired audience is refused.
- An action's secret is bound to its own action, written once and never read back
  into a response, a page, or a log. A GitHub Release action has no secret: it
  borrows the project's one GitHub source and its token, and fails when the
  project has none or more than one.
- No outbound client follows a redirect, and a redirect is never a delivery. A
  Slack webhook URL may only name an origin the deployment allows, and a
  Confluence site must be one label beneath `atlassian.net` over HTTPS with
  nothing after the host; both are checked when stored and again before every
  delivery. A Microsoft Teams callback is checked the same way, against the
  Workflows shape: HTTPS, one label beneath
  `environment.api.powerplatform.com`, the trigger path, and its own signature.
  A Zendesk subdomain is one DNS label, never a URL, so an action reaches only
  its own help centre. Notion's own address is deployment configuration, never
  something an action can choose, and the API version a page is written against
  is pinned beside the body that version accepts.
- Both Notion writes name `markdown_version` `v2`. In text, never in code, an autolink, or a link
  target, each `<` and `$` is escaped, and an image inside a line becomes a link: one Notion tag
  or such an image makes v2 refuse the whole page. The heading ReleaseFlow wrote is left out, a
  person's is sent, and a warning is logged by its code, never its message (ADR-0024, amended
  2026-12-24).
- The links Notion adds to a page are removed after the delivery is recorded, in a step that never
  changes how it ended, taken only when no delivery can be claimed, and never while a correction
  writes the page. A link is Notion's only when its address is `http://` and the text itself and the
  note has no such link there. The page is read before every write, and anybody else's edit ends the
  step for the whole page: one more write would hide that edit from a correction. At most 40 calls and
  one minute; a write that may have landed is never repeated, and a link left is always reported
  (ADR-0024, amended 2026-12-31).
- A delivery made of more than one call fails by where it got to. Nothing is
  published until Zendesk's article call, so every way its token call can fail is
  `FAILED`, a 5xx included: only a call that may have written something becomes
  unknown.
- A page an Action leaves behind cannot be found again: the marker it carries
  names the run that wrote it and nothing reads it back, so an unconfirmed page
  stays unknown until a person accepts a second one.
- A rule is written freely and starts disabled; enabling it is where ReleaseFlow
  promises the deliveries can be made. Archiving or disabling a rule cancels the
  runs it had not finished.
- GitHub Actions stay pinned to commit SHAs, images to digests, and downloaded
  CI tools to SHA-256 checksums. Compose secrets never get default values.
- The documentation site is published from `main` alone, so it describes the latest
  release, and only its deploy job may write to GitHub Pages. Its dependencies pass
  a high-severity audit; an advisory is excused only when no release fixes it, as
  `scripts/ci/audit-npm.sh` defines that (a fix no parent accepts, after a failed
  override, counts as none), with its reason there; the script fails once it is
  fixed. The application's own npm dependencies pass the same audit by the same rule.
- The quickstart reads its configuration only from the `.env` beside it. It never
  overwrites one, never prints a secret it wrote, and refuses to start against a
  database volume whose `.env` is gone. It installs nothing, asks for no privilege,
  and runs with bash 3.2. Its `compose.yaml` names the image only by the digest a
  release pushed, and forwards the same variables as the demo stack.
- A tag is the release, the only input to it, and the version. The POM says
  `${revision}` and is never edited to name a version; the Release workflow
  builds with `-Drevision` from the tag. Publishing refuses a tag that is not an
  ancestor of `main` (a release candidate: not on its `release/` or `hotfix/`
  branch), or that `CHANGELOG.md` has no dated entry for, so a mistaken tag fails
  rather than ships. Releases are cut with `scripts/release.sh`, never by hand.
- Pages and the API are never cached: they keep Spring Security's `no-store`, and only the
  public changelog sets lifetimes of its own. Beside an earlier public revision, only a
  content-hashed asset URL is immutable, and every page links its assets by one, an error page
  included. Its plain path answers with `no-store`, a stale hash of a real asset gets the
  current file with `no-store`, a trailing slash answers as the path without it, anything else
  under those paths is `404`, and no asset sends `Last-Modified`.
- The management port is not a product endpoint. It binds to loopback unless a
  deployment moves it onto a private network, it is never published, and it
  serves only health without component details and the Prometheus scrape; the
  application port serves none of it.
- A metric label comes from a finite set and never from data. No Organization,
  Project, release, rule, run, action, model, external reference, or error text
  is ever a label, and every series is registered at zero at startup so a query
  never meets a series that is not there.
- The workspace overview offers one next step, never a list, and the order that
  picks it belongs to the step rather than to the page. Which Project a page
  opens on may be remembered, but a remembered Project is never authority: it is
  looked up against the principal's Organization like any other.
- A page answers a browser with a page. Problem Details are for a caller that
  asked for them, and for everything under `/api`.
- A metric is recorded after the write it describes: a classification once its
  transaction returns, a delivery once its outcome is durable and only while
  this worker held the claim. `FAILED` and `UNKNOWN` are never added together,
  because an unconfirmed delivery may have arrived.
- A person's interface language and an Organization's output language are two
  different things and never mix. The interface language is picked per request —
  a `?lang=` on a GET, then cookie, then account, then `Accept-Language`, then the
  first configured language — each step narrowed to a language the deployment
  ships. `?lang=` is kept in the cookie, never on the account, and never on a
  publicly cached page. It decides
  nothing about what ReleaseFlow writes: a published note keeps the language it
  was published in.
- A failure a person reads carries a bundle key and the values its sentence
  fills in, never a finished sentence. Only a Problem Details `title` and
  `detail` are translated; the `code` is what a caller matches on and never
  changes. Recorded evidence — a stored AI failure, a classification reason, a
  trigger's detail, a provider's own name — stays as it was recorded.
- A missing translation is served as its key, so a gap shows on the page and in
  tests rather than falling back to another language.

## Commands

Use JDK 21. Docker must be running because persistence tests use PostgreSQL
Testcontainers; H2 is not permitted.

Running the application also requires a Base64-encoded 32-byte value in
`RELEASEFLOW_CREDENTIAL_MASTER_KEY` in addition to the database environment
variables documented in `README.md`.

```bash
./mvnw test
./mvnw verify
npm ci && npm run e2e:install && npm run e2e
./mvnw spring-boot:run
PATH="$PWD/node:$PATH" ./node/npm run watch
docker compose -f docker-compose.demo.yml up --build
npm --prefix website ci && npm --prefix website start
npm --prefix website run build
```

The Compose stack reads `.env`; copy `.env.example` and replace every
placeholder first.

The Maven build installs Node.js and npm into `node/` and compiles
`static/css/application.css` into `target/classes`; do not commit `node/` or
`node_modules/`. The documentation site in `website/` has its own `package.json`;
never add its dependencies to the root one.
