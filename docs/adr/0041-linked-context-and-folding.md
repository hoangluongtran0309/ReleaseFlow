# ADR-0041: One piece of work once: branch and Linear keys, folding suggestions, and issue status at review

- Status: Accepted
- Date: 2026-11-02
- Amends: [ADR-0019](0019-jira-sources-and-linked-context.md), for where a key is found,
  which trackers a key links to, and when a linked issue's status is read
- Builds on: [ADR-0013](0013-context-sufficiency-and-duplicates.md), whose possible duplicates are
  evidence only, and [ADR-0033](0033-change-exclusion.md), whose exclusion takes a reason
- Amended: 2026-11-30, for a fold that rejects, a tracker change whose work already shipped,
  and a fold a reviewer chooses; see
  [the amendment](#amendment-2026-11-30-after-the-release-and-without-evidence)

## Context

One piece of work should appear once in a release note, linked to its tracker issues, with
each issue's status as it was when the release was reviewed. dbvault, the project
ReleaseFlow is tested against end to end, shows where that fails (issue #19):

- **v0.2.0** published `#21` and `DBV-12`, `#30` and `OPS-7`, and `#27` and `DBV-19` as two
  items each, and showed `DBV-44` "In Progress" in the release that shipped its fix.
- **v1.2.0**, accepted on 1.1.0, took in the stories `DBV-46`, `DBV-47`, and `DBV-48` as
  changes of their own beside `!10`, `#56`, and `#61`, and a reviewer rejected each one by
  hand. `#56` names its story only in its branch, `feature/DBV-47-retention-preview`, so
  nothing linked it. `!10` and `#61` were linked while their stories were In Progress, and
  that status is what their notes showed; `DBV-49` stayed In Progress while `#63` shipped.

What ReleaseFlow does today:

- `LinkedContextEnricher` scans a code change's title, description, target branch, and
  commit messages, and only for keys of the Project's Jira project. A Linear change gets no
  linked context, and a Linear identifier in a code change links to nothing.
- The head branch of a GitHub pull request and the source branch of a GitLab merge request
  are **already stored**, from webhooks and from the history import alike
  (`changes.head_branch`, V31, [ADR-0035](0035-evidence-bound-notes-and-audience-relevance.md)),
  but only to recognise a dependency update; the enricher does not scan them.
- `JiraKeys` refuses a key followed by a hyphen, as the old project did, and ADR-0019 and
  `docs/sources.md` state it: `feature/APP-3-export` names no issue.
- A linked issue keeps the title and status read when its change was recorded, and a note
  prints that status however long ago it was read.

The captured dbvault data says more about v0.2.0 than the issue's summary does:

- `#21` names `DBV-12` in its description only, as `Spec: DBV-12-quartz`: a key followed by
  a hyphen, outside a branch. Its branch is `feature/quartz-schedules`.
- `#30` and `OPS-7` share no key anywhere: not in the title, description, branch
  (`ci/rotate-s3-test-credentials`), or commits. They are tied by a possible duplicate
  (ADR-0013, similarity 0.947) that a person **confirmed**.
- `#27` and `DBV-19` share neither a key nor a duplicate candidate: the pull request, its
  branch (`docs/s3-storage-guide`), and its commits never name the story.

## Decision

### 1. Head branches are scanned for keys

- The enricher adds the change's stored head branch to the text it scans, after the target
  branch. A change recorded before V31 has none and is scanned as before; nothing is
  migrated, and no provider is asked for a branch it did not send.
- **Inside a branch name**, a key followed by `-`, `/`, or `_`, or by the end of the name,
  counts: `feature/DBV-47-retention-preview`, `DBV-47/preview`, and `bugfix/dbv-47_restore`
  each name `DBV-47`. What may come before a key is unchanged, and so is the rest of the
  pattern: the project's own key, case-insensitive, a number without a leading zero, and at
  most ten keys per change.
- **In a description or a commit message**, a key followed by `-` and a lowercase word
  counts too, as in `Spec: DBV-12-quartz`, but only when its prefix is the key of one of
  the Project's tracker sources: its Jira project key or its Linear team key (`DBV` and
  `OPS` for dbvault). Any other prefix keeps the strict rule, so `ISO-8601-compliant`
  never links. A key followed by `-` and anything else, such as `DBV-12-3` or `DBV-12-Q`,
  still names nothing. This links `#21` to `DBV-12`.
- **In a title and a target branch** the strict rule of ADR-0019 stays: a key followed by
  a hyphen names nothing.
- Tests show the false positives stay out: `XDBV-47`, `DBV-047`, `DBV-47a`, `DBV-4x`, a key
  of another project, a key inside a longer token such as `release/2026-DBV-47x`, and
  `ISO-8601-compliant` in a description of a Project whose trackers are `DBV` and `OPS`.

### 2. Linear identifiers link like Jira keys

- A Linear identifier, such as `OPS-7`, links to the Project's Linear source as a Jira key
  links to its Jira source: the same places scanned (including head branches, by the rule
  above), the same ten-key limit, case-insensitive, matched by the source team's key.
- The team key is not stored today, since a Linear source is identified by its team's ID.
  It is read once over GraphQL when a source is connected, and once for each existing
  source at its first enrichment after this change, and kept; a team whose key cannot be
  read links nothing and adds `LINKED_CONTEXT_UNAVAILABLE` to the change being enriched.
- Each identifier is read over Linear's GraphQL API with the source's token, outside any
  transaction, and kept only when the issue belongs to the source's team. The rules of
  ADR-0019 hold unchanged: linked issues are evidence only, never settle a change, and an
  identifier found but not read adds `LINKED_CONTEXT_UNAVAILABLE`.
- A Project with a Jira project and a Linear team of the same key reads the key from both;
  each source answers for its own issues.
- A Linear change itself still gets no linked context, as today.
- A linked issue records which tracker it came from (`JIRA` or `LINEAR`) and its status
  category, `open` or `done` (Jira's status category `done`; Linear's state type
  `completed` or `canceled`). Issues recorded before keep neither, and their category is
  unknown, which counts as not done.

### 3. Folding suggestions on a release's Review tab

- While a release is in review, ReleaseFlow suggests folding a **tracker change** (a Jira or
  Linear change) into a **code change** (a GitHub or GitLab change) of the same release
  when either:
  - the code change holds the tracker change's key as a linked issue, from either tracker;
    or
  - a person confirmed the two as a possible duplicate (ADR-0013).
- A suggestion names its evidence: the key and where it was found, or the confirmed
  duplicate and who confirmed it. It is computed from what is stored; it calls no provider.
- **Evidence only.** A person accepts or dismisses each suggestion; nothing is folded on
  its own, and a change is never merged into another or deleted.
- **Accepting** keeps the issue as the code change's linked context, adding it from the
  tracker change's own record when the code change does not hold it yet (a confirmed
  duplicate), and takes the tracker change out of the note, in one of two ways the person
  chooses:
  - **reject** it from the release, as a review decision ([ADR-0010](0010-release-review-lifecycle.md)), so it is available
    again; or
  - **exclude** it from releases (ADR-0033), with a reason prefilled as
    "`DBV-12` is tracked by `#21`, which carries the release-note entry." and editable.
- **Accepting keeps the work's flags.** The code change becomes breaking when the tracker
  change is, and security when the tracker change is (an OR; neither is ever cleared). When
  that changes a flag, the fold is recorded as a review of the code change by the person
  who accepted it, and as the release's decision on the code change, naming the folded
  change; the suggestion says so before it is accepted. A code change that is Unknown
  cannot be reviewed as it is, so a fold that would change its flags is refused until it
  has a category. Without this, folding `OPS-7` (security) into `#30` (not security)
  dropped v0.2.0's security count from 3 to 2.
- Each suggestion is decided once, by one person, with the time and, for an acceptance,
  the way chosen; a dismissed suggestion is not offered again in that release. A release
  returned to draft keeps its decisions.

### 4. Issue status as of review

- **Requesting review queues one read job for the release.** A worker claims it with
  `FOR UPDATE SKIP LOCKED` and reads each distinct linked issue of the release's changes
  again, from its own tracker, outside any transaction: a Jira issue's status and status
  category, a Linear issue's state. A read that fails is retried with backoff, at most
  five attempts in all; an issue still unread then keeps its recorded status. Returning to
  draft and requesting review again reads again.
- **What a note may show.** For each linked issue, templates get:
  - `status`: the status as of review when it was read, otherwise the recorded one;
  - `recordedStatus`: the status read when the change was recorded;
  - `statusAtReview`: the status as of review, empty when it was not read.

  **A status that is open, or whose category is unknown, is empty in every one of them
  unless a person accepted it**, so a published note never shows an open status that
  nobody chose to show.
- **An empty status prints nothing.** Every template ReleaseFlow ships that prints a status
  wraps it as `{{#status}} ({{status}}){{/status}}`; the presets print no linked issue
  today, so none changes yet. A template that prints `({{status}})` bare prints `()` for an
  empty status, so the upgrade note in the release-notes guide tells administrators to wrap
  theirs the same way, with a line of dba's template before and after. The CHANGELOG says
  that `{{status}}` is now the status as of review, and can be empty.
- **The release warns** on its Review tab, and in `GET` of the release, about each linked
  issue still open as of review while its change ships, with **Show this status**: a
  person accepts showing that status, once, recorded with their name, the time, and the
  status they accepted. A later read that returns another status asks again. The warning
  never blocks approval or publication.
- **A folded issue is read as of review too.** An issue that a fold adds to a code change
  queues the release's read again; the read takes only issues not yet read at this review,
  so it asks the tracker for that issue alone, and a retry asks only for what is still
  unread.
- Notes written at approval use the statuses read by then. A read that finishes later
  renders again the notes that still follow their template, until publication, as a
  translation does; publication does not wait for a read.

### 5. Cost

No decision adds an AI request, a DeepL request, or a GitHub or GitLab request.

| Decision | Requests added |
| --- | --- |
| 1. Head branches | None: the branch is already stored from the webhook or the import's list. |
| 2. Linear keys | Linear GraphQL: one request per Linear source, once, for its team key; then, per code change that names Linear identifiers, one request per distinct identifier, at most ten, with ADR-0019's bounded retries. Only Projects with a Linear source. |
| 3. Folding | None for a suggestion, which comes from stored linked issues and duplicate decisions. An accepted fold that adds an issue to a code change makes one read of that issue, as decision 4 reads, with its retries. |
| 4. Status at review | Per review request, one Jira request per distinct Jira key and one Linear request per distinct Linear identifier among the release's changes, each retried at most four more times. For dbvault's recorded links that is 8, 9, 6, 4, and 2 Jira reads for v0.1.0 to v1.1.0, before the keys decisions 1 and 2 add. |

## Consequences

- `#56` links `DBV-47` from its branch, and `!10`, `#56`, and `#61` each get a folding
  suggestion for their story in v1.2.0; accepting the three makes each piece of work one
  item, where a reviewer had to find and reject them by hand.
- In v0.2.0, `#21` links `DBV-12` from its description and gets a suggestion, and `#30` and
  `OPS-7` get one from their confirmed duplicate. `#27` and `DBV-19` get none, since no
  evidence ties them: a reviewer rejects or excludes `DBV-19` with a reason (ADR-0033), as
  today.
- `DBV-44`, `DBV-49`, and every story still open when its release is reviewed no longer
  print an open status in a note unless a person accepts it.
- The dbvault expectations this targets, once the workspace's replay acts on suggestions
  and statuses as a reviewer would: **E14** (no open status in v1.1.0's dba note) flips
  from the status rule alone; **E36** (one item per story in v1.2.0) flips when the three
  suggestions are accepted; **E06** (one item per pair in v0.2.0) flips for `#21` and
  `DBV-12` and for `#30` and `OPS-7` when their suggestions are accepted, and for `#27` and
  `DBV-19` only when the replay rejects or excludes `DBV-19`, since nothing suggests it.
- The golden release notes (#18) change where a linked issue's status is open: their dba
  template prints `({{status}})` bare, so those lines end in `()`, since nobody accepts the
  statuses in that run. The snapshots are regenerated from the workspace, never edited
  here.
- Custom templates that print `{{status}}` read the status as of review now, and wrap it
  in a section so that an empty status prints nothing.
- A Linear team renamed after its issues were written about keeps matching only its new
  key.
- One new job table and worker, for the reads at review, with the queue rules every other
  job follows; a table for folding decisions, with the flags an acceptance added; a table
  for statuses as of review and their acceptances; a column for a Linear source's team key;
  a column naming the folded change on a release's decision.

## Not decided here

- **Folding without evidence.** `#27` and `DBV-19` share nothing ReleaseFlow can see.
  Rejecting `DBV-19` from the release, or excluding it with a reason (ADR-0033), already
  covers such a pair. A reviewer's own "fold into…" action on the Review tab, choosing the
  code change, is a possible later action; this record does not add it.

## Amendment, 2026-11-30: after the release, and without evidence

- Status: Accepted
- Tracked by: [#110](https://github.com/hoangluongtran0309/ReleaseFlow/issues/110) and
  [#74](https://github.com/hoangluongtran0309/ReleaseFlow/issues/74)
- Refers to: [ADR-0010](0010-release-review-lifecycle.md) (a rejection is a review decision),
  [ADR-0013](0013-context-sufficiency-and-duplicates.md) (duplicate similarity), and
  [ADR-0033](0033-change-exclusion.md) (exclusion)

The decision above stands. This amendment decides what an accepted fold leaves behind for the
next release (#110), and gives a reviewer a fold of their own for a pair with no evidence,
which "Not decided here" left open (#74).

**Context.**

- **A fold that rejects leaves the story for the next release** (dbvault acceptance 1.3.0,
  finding 28). On 2026-11-09 dbvault Lead accepted four folds in v1.3.0 with reject: `DBV-49`
  into `#65`, `DBV-50` into `#66`, `OPS-17` into `#67`, and `OPS-16` into `!13`, all by linked
  key. Reject is the page's primary button and asks for no reason, so none was stored. After
  v1.3.0 was published, the four stories were in no release and not excluded, and v1.4.0
  could suggest no fold for them, since their code changes had shipped. **Add all
  available** would have added 12 changes instead of 8. An Inbox card names neither the
  release a change went into nor the fold that took it out of one. On the lab the four were
  excluded by hand before v1.4.0.
- **A story and the pull request that does its work, written independently, share no
  evidence** (finding 25). `DBV-52` and `#70` score 0.619 (title 0.737, content 0.522), far
  below `RELEASEFLOW_DUPLICATE_THRESHOLD` (0.82). In v0.2.0, `#27` and `DBV-19` share neither a
  key nor a candidate.
- **Every tracker and code change pair inside each captured release**, scored with
  `DuplicateSimilarity` as ReleaseFlow scores a candidate (an offline replica over fixture set
  v4, nine releases, 580 pairs; it reproduces the recorded 0.619, 0.947, 0.971, and 0.940):

  | Pairs | Scores |
  | --- | --- |
  | The same work, tied by a key | 0.298 to 0.971 |
  | The same work, no key: `DBV-19`/`#27`, `OPS-13`/`#48`, `DBV-47`/`#56`, `DBV-52`/`#70` | 0.327, 0.352, 0.503, 0.619 |
  | Different work, the highest in each release | 0.118 to 0.290 (`DBV-53`/`#75`, v1.4.0) |
  | `DBV-19` against the wrong pull request of the same S3 work, `#23` | 0.288 |

**Decision.**

1. **A fold that rejects asks for a reason, as one that excludes does.**
   - A suggestion has one reason field for both removals, prefilled as today ("`DBV-49` is
     tracked by `#65`, which carries the release-note entry.") and editable.
   - Before it is accepted, the suggestion says what each removal leaves. A reject leaves
     the tracker change available to later releases, where it is marked as shipped
     (point 2). An exclude means no release offers it again.
   - For an administrator, the exclude button is the primary one and reject the secondary.
     A member, who cannot exclude, has reject only, as today.
   - From `V43` on, every accepted fold needs a reason, whichever its removal. An exclude
     already needed one (`V35`), so the new requirement is the reject. A dismissal ("not the
     same work") still takes none.
   - In the API, an `ACCEPT` with `REJECT` and no reason is `400 invalid_fold_decision`, as an
     `EXCLUDE` without one already is. The reason is stored on the fold decision.
   - A reject recorded before `V43` keeps no reason, and every place that shows one says "no
     reason recorded". The four from v1.3.0 are such rejects.
2. **A tracker change whose work already shipped is marked.** Its work shipped when a code
   change of the same Project, in a published release, holds the tracker change's key as a
   linked issue from the same tracker, or was confirmed as its duplicate.
   - An accepted fold adds the key to the code change, so a folded story counts, whichever
     removal took it out.
   - This is computed from stored rows and calls no provider. It is evidence only: it never
     removes, excludes, or blocks anything.
   - The mark names each such code change and its release ("`DBV-49`: its work shipped in
     v1.3.0 with `#65`"). It appears on the change in **Available changes** and in the
     release's own list, in draft and in review.
   - In **Available changes** an administrator also gets **Exclude: already shipped**, with
     the reason prefilled with every code change and release that carries the story, the
     latest first ("`DBV-49` shipped with `#65` in v1.3.0, `#63` in v1.2.0, which carry its
     release-note entries."), and editable. It uses the existing exclusion.
   - In the release's own list the change is removed in draft or rejected in review, as any
     change is, and it can be excluded once it is out. An excluded change is never in a
     release (ADR-0033, `409 change_in_release`).
   - The changes API returns the evidence as `shippedWith`, a list of `{changeId, reference,
     releaseId, version}`, wherever it returns changes.
3. **Add all available leaves such a change out, and says so.**
   - `{"allAvailable": true}` adds every available change except a tracker change whose
     work shipped and that no code change in this release, or among those being added, also
     holds. A story whose second pull request is in this release is still added, so its
     suggestion is offered.
   - The page says how many it left out and names each one ("Left out 4 tracker changes
     whose work already shipped: `DBV-49` (`#65`, v1.3.0), …").
   - The left-out changes stay in **Available changes**, marked, to add one by one or to
     exclude. A caller sees them in `GET …/available-changes`.
   - An explicit `changeIds` list adds exactly what it names, as today.
4. **An Inbox card says where its change went.**
   - The card names the release a change is in, by version and status. A change is in at
     most one release.
   - It also names each fold that took a tracker change out of a release: the code change,
     the release, the removal, the reason, and who decided it, and when.
   - The changes API returns the same as `release` and `folds`.
5. **A reviewer can fold a tracker change by hand.**
   - On the Review tab of a release in review, each tracker change offers **Fold into…**.
     It is a choice among the release's code changes, in the release's order, with the
     removal and reason of point 1.
   - Any member can decide it, and excluding takes an administrator, as with a suggestion.
   - It keeps every guarantee of an accepted suggestion. A person decides it, and nothing
     is folded on its own. The tracker change's issue is added to the code change from its
     own record and read as of review (section 4 of the decision above).
   - The flags carry over as an OR, recorded as a review naming the folded change. Each
     choice says beforehand which flag it would add ("`#27` becomes security"), and a code
     change still Unknown is refused when a flag would change. A change that is processing
     cannot be folded.
   - The decision's evidence is `CHOSEN`, shown as "chosen by <name>".
   - If the pair has a suggestion not yet decided, folding it this way decides that
     suggestion, with its own evidence.
   - A tracker change and release keep at most one acceptance. A dismissal ("not the same
     work") still ends the suggestions of that tracker change in that release, but a person
     may still fold it into another code change. Folding it into the code change they
     dismissed is refused.
   - In the API, it is `POST /api/projects/{projectId}/releases/{releaseId}/folds` with
     `{"trackerChangeId", "codeChangeId", "removal", "reason"}`, answering the release.
6. **No release-scoped similarity.**
   - The pairs above leave 0.037 between the lowest true pair with no key (0.327) and the
     highest pair of different work (0.290). For the same story, the right and the wrong
     pull request differ by 0.039. A threshold fitted to nine releases with that margin
     would be crossed by the next one.
   - A wrong suggestion, once accepted, moves an issue and its flags onto the wrong change.
   - **Fold into…** reaches every such pair with a person's choice. The choice is not
     ranked by score either.

**What it changes.**

- **The AI request does not change.** Automatic classification happens once per change, at
  intake, before any release holds it, and nothing here touches intake, the enricher, the
  prompt, or a catalog. The two requests a person starts (**Send to AI** and the missing
  narratives) send the change's stored linked issues. After a fold, a chosen one included,
  they carry the folded issue, as they already do after an accepted suggestion. No replay
  starts either today.
- **No AI or DeepL request is added.** A chosen fold adds one tracker read at review
  (section 4 of the decision above), for the issue it moves onto the code change, as an
  accepted suggestion does.
- **One migration, `V43`.**
  - `release_fold_decisions.evidence` allows `CHOSEN`.
  - Its key becomes (release, tracker change, code change), with a unique partial index
    keeping one `ACCEPTED` row per release and tracker change.
  - The removal check is split in two.
    - What `V35` checked stays a validated constraint over every row: an acceptance has a
      removal, a dismissal has neither a removal nor a reason, and an exclude has a reason.
    - The new rule, that an acceptance has a reason, is added `NOT VALID`. Postgres then
      checks it on every row inserted or updated afterwards, but not on the rows already
      there.
  - Why `NOT VALID`: the four rejects of v1.3.0, recorded on 2026-11-09, stay exactly as
    recorded, and show "no reason recorded", rather than getting a reason nobody gave. Only
    a person's decision may state why a story left a release, and no backfill could. Nothing
    ever runs `VALIDATE CONSTRAINT` on it, since it would fail on those rows.
  - An update of an old row is checked like a new row, so an old reject could only be
    changed by giving it a reason. Nothing changes one: ReleaseFlow only inserts fold
    decisions, each decided once (section 3 of the decision above). Building `V43`'s new key
    and partial index reads every row to check that each is unique, which they are, but
    `V43` rewrites no row, so it never checks the `NOT VALID` rule on the old ones.
  - A `pg_dump` keeps the constraint `NOT VALID` and adds it after the data, so a copy of
    the lab restores with its four rejects as they are.
  - Nothing else is stored. The shipped mark, the left-out count, and the Inbox card are
    computed.
- **No new error code.** `invalid_fold_decision` gains its detail keys in both bundles: a
  reject without a reason, a change not in the release, a pair that is not a tracker change
  and a code change, and a pair that was dismissed. A release that is not in review is
  `409 release_status_conflict`, and a processing change is `409 change_processing`.
- **Docs:**
  - the folding section and Available changes in `docs/release-notes.md`;
  - the Inbox card in `docs/changes.md`;
  - the endpoint, fields, and `allAvailable` in `docs/api.md`;
  - the architecture and implementation status pages;
  - `CHANGELOG.md`, where point 3 and the required reason are under Changed;
  - the Vietnamese copies of each guide.

**Consequences.**

- In dbvault v1.4.0, the four stories rejected in v1.3.0 are marked as shipped: `DBV-49` with
  `#65` in v1.3.0, whose fold named it, and with `#63` in v1.2.0, which lists its key too;
  `DBV-50` with `#66`, `OPS-17` with `#67`, and `OPS-16` with `!13`. **Add all available** adds 8
  changes and names the four it left out.
- In v0.2.0, a reviewer folds `DBV-19` into `#27`. `#27` keeps `DBV-19` as a linked issue, and
  the read at review asks the tracker for `DBV-19` alone. The dba note prints it on `#27`'s
  item, and **E06** flips for that pair once a replay makes this fold.
- A client that rejects in a fold without a reason is refused. rf-regression's
  `--accept-folding` does that today.
- A replay that keeps its captured decisions changes nothing in a note.
