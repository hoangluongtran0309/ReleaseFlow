# ADR-0048: Keeping every review of a change

- Status: Accepted
- Date: 2026-12-10
- Amends: [ADR-0010](0010-release-review-lifecycle.md), whose return to draft deletes a
  release's decisions, and with them the only record that the release's review covered a
  change; and the single review a change has kept since `V6`, which no ADR decided
- Refers to: [ADR-0005](0005-immutable-release-note-snapshots.md) (changes stay reviewable
  after publication), [ADR-0033](0033-change-exclusion.md) (exclusion),
  [ADR-0041](0041-linked-context-and-folding.md) (folds),
  [ADR-0042](0042-source-lifecycle-and-health.md) (a source and its changes are kept),
  [ADR-0043](0043-member-roles-and-removal.md) (removed members),
  [ADR-0046](0046-correcting-a-published-note.md) (corrections and the lock order), and
  [ADR-0047](0047-editing-an-approved-release.md) (edits after approval)

This record decides issue #143 and writes no code. Nothing it describes exists yet. What it
says about the code describes `develop` at `e22c07c`.

## Context

A change keeps only its latest review. `ChangeReviewService.review` writes the reviewer, their
name, and the time over the previous ones on the change (`reviewed_by`, `reviewer_name`,
`reviewed_at`, `V6`). A release's decision (`release_change_reviews`, `V12`) is replaced by a
later one, and deleted when the release returns to draft or is discarded (ADR-0010).

In the 1.3.0 acceptance run, correcting dbvault v1.4.0 took two returns to draft and three
approvals (dbvault finding 33). The second review replaced the reviewer shown on a change. The
first reviewer, since removed, no longer shows anywhere. ADR-0047 removed the case that cost
those extra reviews. This record is about the history itself, which
`docs/implementation-status.md` lists as deliberately deferred.

`ChangeReviewService.review` is called from four places:

- the Change Inbox's review, on the page and through `POST …/changes/{changeId}/review`;
- a release's decision, `APPROVE` or `EDIT`, with an optional note (`ReleaseService.decide`);
- a fold that carries a tracker change's breaking or security flag over to the code change
  (`ReleaseService.carryFlags`, ADR-0041).

The decision's action, its note, the release, and the folded change are known only to the
caller. The change's own review columns are read in many places:

- `V6`'s constraints tie `needs_review` and `classification_source` to `reviewed_at`;
- the Inbox's reviewed filter reads `reviewed_at`;
- `reviewed_at` decides whether the AI may still be asked, and whether a suggested category or
  a later trigger still applies;
- every `ChangeView` carries the reviewer.

## Decision

### 1. What a review is

- **A review is one call to `ChangeReviewService.review`,** and nothing else. It records a
  person's confirmation or correction of a change's category, breaking flag, and security flag.
  Each call adds exactly one row to `change_reviews`, in the same transaction as the change.
- **The row records who, when, and where from:**
  - the reviewer, as their user and their display name then;
  - the time, the same instant written to the change's `reviewed_at`;
  - the origin:
    - `INBOX`: the Change Inbox, on the page or through the API.
    - `RELEASE_DECISION`: a release's decision. The row records the release, its version then,
      the action (`APPROVE` or `EDIT`), and the decision's note.
    - `RELEASE_FOLD`: a fold that carried flags over. The row records the release, its version
      then, and the folded tracker change.
  - the category it recorded, as the change's snapshot (code, display name, group), and the
    breaking and security flags;
  - whether it corrected the classification (any of the three differed from the change's) or
    confirmed it.
- **These are not reviews, and add no row:**
  - a change's summary or narrative edit;
  - an exclusion or an inclusion (recorded on the change itself, ADR-0033);
  - a duplicate decision;
  - an approved category suggestion;
  - a rejection from a release in review, which removes the change from that release;
  - an edit after approval (ADR-0047);
  - a correction of a published note (ADR-0046).
- **Nothing updates or deletes a row.** A trigger refuses both, whether a statement or another
  table's cascade asks, as `V40`'s revision triggers do. Section 4 shows that nothing deletes
  the change or the reviewer a row names.

### 2. The change's current review stays a column beside the table

- `reviewed_by`, `reviewer_name`, and `reviewed_at` stay on `changes` and keep every reader they
  have. Deriving them from the latest row would change `V6`'s constraints, the Inbox filter, the
  AI's eligibility, and every `ChangeView`, for no new behaviour.
- **`Change.review` is the only write to the three columns.**
  - `Change.received` creates every change with all three empty.
  - `Change.review` is the only method that assigns them. No JPQL or SQL in `src/main` updates
    them, and no migration since `V6` writes them.
  - Intake answers `DUPLICATE` for a change it already holds, so a webhook or an import never
    updates one. Classification (`Change.apply`), the AI, enrichment, exclusion, an approved
    suggestion, and a later review trigger leave the three columns alone.
  - Nothing clears them. Once a change is reviewed it stays reviewed: `addReviewTriggers` asks
    for review only while `reviewed_at` is empty.
- **They always equal the latest row.**
  - `ChangeReviewService.review` takes the change with a row lock before it reads the clock, so
    two reviews of one change are ordered in time. Today it reads the change without a lock, so
    the Inbox and a release decision racing on one change could leave the change naming the
    earlier review.
  - `changes_review_in_history` is a deferred constraint trigger on `changes`. It refuses a commit
    in which a change's `reviewed_at` or `reviewed_by` took a new value with no `change_reviews`
    row of that change with that time, reviewer, and name. A future path that reviews without the
    service fails in tests rather than leaving a gap in the history.
  - **It costs other updates nothing.** It fires only `AFTER UPDATE OF reviewed_at, reviewed_by`,
    with a `WHEN` clause that requires `NEW.reviewed_at` to be set and `reviewed_at` or
    `reviewed_by` to be distinct from their old values. PostgreSQL evaluates a constraint
    trigger's `WHEN` as the row is updated, not at commit, and queues nothing when it is false.
    Hibernate writes every column on each update of a change, so the column list alone would
    match every update; the `WHEN` clause leaves one comparison per row.
  - **A change to `NULL` is not checked.** Clearing a review is not a review and adds no row.
    `V6`'s check keeps the three columns empty together. No path clears them today. If one is
    added, the history keeps every earlier review while the change reads unreviewed, and whether
    the clearing itself is recorded is decided with that path.
  - **An insert is not checked.** No production path creates a reviewed change. The test
    fixtures that insert reviewed changes directly (`TestChanges`,
    `ChangeDatabaseConstraintIntegrationTest`) stay valid; those changes have no history.
- `ChangeReviewService.review` takes the origin from its caller, as a value naming the origin and
  its release, action, note, or folded change. It stays the only way to review. The Inbox and
  the API pass `INBOX`, `ReleaseService.decide` passes `RELEASE_DECISION`, and
  `ReleaseService.carryFlags` passes `RELEASE_FOLD`.

### 3. Lock order

The paths that review or exclude a change, or decide or fold it in a release, take these row
locks:

| Path | Locks, in order |
| --- | --- |
| Inbox review, on the page or through the API | the change (new) |
| Exclusion and inclusion | the change |
| Release decision | the release, then its one change (the change is new) |
| Fold | the release, then the code change and the tracker change in ascending ID order (today: the code change, then the tracker change when it is excluded) |
| Adding changes to a draft | the release, then each change `FOR SHARE` (`V29`'s trigger) |

- **The order is rule, then release, then changes in ascending ID.** A transaction that locks
  more than one change takes them in ascending ID after the release. A fold is the only one that
  does: it locks both changes as it starts. A release decision locks one change, and approval
  locks none. A decision that one day takes several locks them in ascending ID after the
  release.
- **There is no cycle.**
  - The `change` package imports nothing from `release`, so no transaction that holds a change
    lock goes on to lock a release. Every path that locks both takes the release first.
  - Automation locks a rule, then a release, and nothing locks a release and then a rule
    (ADR-0046). Automation never locks a change, and no review path locks a rule.
  - Two transactions that each want both of a fold's changes are in the same release, so they
    wait for that release's lock first. An exclusion or an Inbox review holds one change and
    waits for nothing else. Sorting the fold's two locks makes the order hold without relying on
    this.
  - Adding changes to a draft takes only shared locks on changes, and shared locks never wait
    for each other. It can wait for an exclusion's or a review's exclusive lock, and neither
    holds a lock it has.
  - Inserting a history row takes `FOR KEY SHARE` on the change, which the review already holds,
    and on the reviewer's `app_users` row. A role change or a removal locks the Organization and
    then updates `app_users`. A removal that frees a unique address may wait for such a review to
    commit. It holds nothing a review takes, and no member path locks a change or a release.

### 4. Nothing deletes a change, a Project, an Organization, or a member

- **In production, nothing does.** No repository delete and no SQL `DELETE` in `src/main` or in
  a migration touches `changes`, `projects`, `organizations`, or `app_users`.
  - ADR-0043 says rows are never deleted by the product, and a removed member keeps their row.
  - ADR-0033 excludes a change rather than deleting it.
  - ADR-0042 keeps a source and its changes, and lists deleting a source with its changes as
    deferred.
- **So V45 cascades nothing.** `change_reviews`' foreign keys to `changes` and `app_users` have
  no `ON DELETE` action, and the append-only trigger refuses a delete whoever asks. A later
  decision to delete changes, such as ADR-0042's deferred item, must decide what happens to their
  history. Until then, such a delete fails rather than dropping the history.
- **Tests clean up by deleting those rows.** On `e22c07c`, 66 test classes delete `changes` or
  `app_users` after each test, 31 of them after a `TRUNCATE` of the tables that refuse a delete.
  `TRUNCATE` fires no row trigger, which is how `release_note_revisions` is cleaned up (`V40`).
  The implementation adds `change_reviews` to each of those cleanups, as a `TRUNCATE` before its
  deletes.

### 5. The migration, `V45`

- **V45 creates `change_reviews`, then one row for every change reviewed before it, then its
  two triggers.** The row's origin is `RECORDED_BEFORE_HISTORY`. It copies the change's
  `reviewed_by`, `reviewer_name`, and `reviewed_at`, and its category snapshot, breaking, and
  security flags as they stand at `V45`. It has no release, action, note, folded change, or
  correction mark.
  - **What a copied row claims.** No migration since `V6` has rewritten a reviewed change's
    category or flags, and only a review sets them on a reviewed change (section 2). So the
    copied values are what the latest review left, with one exception. A change reviewed before
    `V34` had no security flag to confirm. A copied row therefore states the change as it stood
    when history began, under the name and time of its latest review, and the pages say exactly
    that.
  - **Where the review happened is not guessed.** A release decision's `decided_at` is read from
    the clock separately from the change's `reviewed_at`, so no exact match exists, and a later
    Inbox review may have followed it. The copied row says only that it was recorded before
    history began.
- **Earlier reviews cannot be recovered.** They were never stored. The pages and the API say so
  for a change whose oldest row is `RECORDED_BEFORE_HISTORY`.
- **V45 writes to no other table.** It reads `changes` and inserts into `change_reviews`.
  - It touches no `release_audience_notes` row: `V13`'s trigger accepts a note write only while
    its release is `APPROVED`, and V45 has no reason to write one.
  - It touches no `releases` or `release_change_reviews` row either: `V12`'s trigger accepts a
    decision only while its release is `IN_REVIEW`.
  - No note, decision, approval, or publication changes.
- **Its cost** is one insert per reviewed change, inside Flyway's transaction, before the
  triggers exist.

### 6. Folds, edits after approval, and corrections

- **A fold (ADR-0041)** that carries flags over still records one review on the code change,
  naming the person who accepted the fold. Its row is `RELEASE_FOLD`, with the release, its
  version, and the folded tracker change. The fold's reason stays on the fold decision
  (`release_fold_decisions`), which the release page already shows, and is not copied. A fold
  that carries nothing records no review and adds no row, as today.
- **An edit after approval (ADR-0047)** changes the release's summary or upgrade guide link, not
  a change's review. It adds no row, and the release's decisions stay as they are.
- **A correction of a published note (ADR-0046)** records no review. A change of a published
  release can still be reviewed in the Inbox (ADR-0005). That review is an `INBOX` row like any
  other. It is how a person can see that a change was reviewed after a note's latest revision,
  the case ADR-0046's amendment names as reopening its known limit. This record changes nothing
  about corrections.
- **A return to draft (ADR-0010)** still deletes the release's decisions, its approval, and its
  notes. The reviews those decisions recorded stay in the history. A row keeps the release's ID
  and its version as text, with no foreign key, so it still reads "release 1.4.0" after the
  release is discarded.
- **A removed member (ADR-0043)** keeps the name recorded in each of their rows. Nothing marks
  them as removed, as elsewhere.

### 7. What people read

- **The Change Inbox and a release's Review tab** keep their line naming the latest reviewer.
  Below it, a closed disclosure, "Reviews ({count})", lists every review, newest first. It is
  rendered by the server from one query for the changes on the page, with no Alpine.js. Each
  entry shows:
  - the reviewer's name and the time, formatted in the reader's interface language;
  - where it happened: "in the Inbox", "deciding release {version}: approved" or "…: edited",
    or "folding {reference} into it in release {version}";
  - the category as recorded, the breaking and security marks, and whether it corrected or
    confirmed the classification;
  - the decision's note, as written.

  The oldest entry of a change reviewed before `V45` reads: "Recorded when ReleaseFlow began
  keeping every review: the change as it stood then, last reviewed by {name} on {date}. Earlier
  reviews were not kept." Every label is a key in `messages/ui.properties` and its Vietnamese
  translation. The category's display name, the reviewer's name, the version, and the note stay
  as recorded: recorded evidence is not translated.
- **The API.** Each change in `GET /api/projects/{projectId}/changes`, and in a release's changes
  (`GET /api/projects/{projectId}/releases/{releaseId}`), gains `reviews`, newest first, loaded in
  one query per response. Each review has:
  - `reviewerId`, `reviewerName`, `reviewedAt`, `origin`;
  - `releaseId` and `releaseVersion`, `decision`, `note`, `foldedChangeId`;
  - `category` (code and display name), `breaking`, `security`, `corrected`.

  The fields that do not apply to a review's origin are `null`. Existing fields keep their names
  and meanings. `origin` is a code a caller matches on and is never translated.
- **Who may read.** Every member reads the history, as every member reads the Inbox and the
  Review tab today. Reviewing stays open to every member. This record adds no
  administrator-only path, so #159's two checks have no new path to guard. The services take
  the principal and look up each change, and each change's rows, by the principal's
  Organization and the Project.
- **Never cached.** The pages and the API keep Spring Security's `no-store` (#120). They set no
  `ETag` and no `Last-Modified`.
- **Never public.** The history never reaches the public changelog, a note, or an Action's
  delivery. A public entry still names no person (ADR-0046), and its `ETag` still carries the
  entry, its revision, and the reader's language (ADR-0046's amendment of 2026-11-21) and nothing
  from the history. No public response changes.

### Schema

`V45__change_review_history.sql`:

- **`change_reviews`** has these columns:
  - `id` (UUID, primary key);
  - `change_id`, `organization_id`, `project_id`, with a foreign key to
    `changes (id, organization_id, project_id)` and no `ON DELETE` action;
  - `reviewer_id`, with a foreign key `(reviewer_id, organization_id)` to `app_users` and no
    `ON DELETE` action, and `reviewer_name` (120);
  - `reviewed_at`;
  - `origin`, checked against `INBOX`, `RELEASE_DECISION`, `RELEASE_FOLD`, and
    `RECORDED_BEFORE_HISTORY`;
  - `release_id` and `release_version` (50), with no foreign key;
  - `decision`, checked against `APPROVE` and `EDIT`;
  - `note`, valid as `V12`'s decision note is;
  - `folded_change_id`, with a foreign key to `changes (id, organization_id, project_id)` and no
    `ON DELETE` action, so a fold's row names only a change of the same Project, as `V36`'s
    `release_change_reviews_folded_change_fk` does;
  - `category`, `category_display_name`, and `category_group`, as on `changes`;
  - `breaking` and `security`;
  - `corrected`, which is `null` only for `RECORDED_BEFORE_HISTORY`.
- **A check ties each origin to its columns:**
  - a release only for `RELEASE_DECISION` and `RELEASE_FOLD`;
  - a decision only for `RELEASE_DECISION`;
  - a note only for `RELEASE_DECISION`;
  - a folded change only for `RELEASE_FOLD`;
  - none of them for `INBOX` and `RECORDED_BEFORE_HISTORY`.
- **An index** on `(change_id, reviewed_at DESC)`.
- **`change_reviews_append_only`**, `BEFORE UPDATE OR DELETE … FOR EACH ROW`, refuses both.
- **`changes_review_in_history`**, a constraint trigger `AFTER UPDATE OF reviewed_at, reviewed_by
  ON changes`, `DEFERRABLE INITIALLY DEFERRED`, `FOR EACH ROW`, `WHEN (NEW.reviewed_at IS NOT
  NULL AND (OLD.reviewed_at IS DISTINCT FROM NEW.reviewed_at OR OLD.reviewed_by IS DISTINCT FROM
  NEW.reviewed_by))`, requires the matching row described in section 2.

## Consequences

- Every review from `V45` on is kept: who, when, where, and what it recorded. A change reviewed
  twice by two people shows both, after either is removed and after a return to draft.
- Before `V45`, only each change's latest review is known, and the pages say so.
- `ChangeReviewService.review` gains one parameter, a row lock, and one insert. A review costs
  one more row, and a fold takes its two change locks in a fixed order.
- An update of a change that does not review it pays one comparison.
- The Inbox, the Review tab, and two API responses gain the history, from one more query per
  page or response.
- A change, a Project, an Organization, or a member with history cannot be deleted, as none can
  be by the product today, and every test cleanup that deletes them truncates the history first.

## Not decided here

- Comments on a review, reviewer roles, and bulk review stay deferred.
- The history of summaries and narratives is not kept.
- Filtering or searching by reviewer.
- What a path that clears a review, or deletes a change, does with its history.

## Amendment, 2026-12-11: the constraint trigger's name, and the note's origin

This record first named its constraint trigger on `changes` `changes_review_recorded`. That name
collides with `V6`'s CHECK constraint `changes_review_recorded` on the same table: PostgreSQL
keeps one namespace for a table's constraints, and a constraint trigger is one, so `V45` could
not create it. The trigger is `changes_review_in_history`, in section 2 and in the Schema list.
Nothing was built under the old name, and `V6` is unchanged.

The Schema list tied a release, a decision, and a folded change to their origins, and left the
note out. Section 1 records a note only for a release's decision, so the same check ties it: a
note only for `RELEASE_DECISION`.
