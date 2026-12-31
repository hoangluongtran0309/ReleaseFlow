# ADR-0013: Context sufficiency and possible duplicates

- Status: Accepted
- Date: 2026-09-15
- Amended: 2026-12-25, for an AI answer that cannot say what changed; see
  [the amendment](#amendment-2026-12-25-an-answer-that-cannot-say-what-changed), and 2026-12-31, for
  what the AI is told to answer without evidence; see
  [the amendment](#amendment-2026-12-31-the-ai-is-told-what-to-answer-without-evidence)

## Context

The AI summarizes every pull request the same way, including ones that say
almost nothing, such as a title of "fix" and an empty description. For those it
tends to write plausible filler, which can reach a release note unnoticed.
Nothing notices either when two pull requests do the same thing, so both can
appear in a note. Reviewers need these cases pointed out, with evidence, without
the application deciding for them.

## Decision

- **Evidence only.** Both signals only add a need for review, like every other
  review trigger. Neither clears review, merges changes, nor removes one.
- **Context sufficiency.**
  - The single AI request also returns `context_sufficiency`: a score from 0
    to 100 and short reason codes for missing evidence. The request states the
    threshold (`RELEASEFLOW_CONTEXT_THRESHOLD`, default 60, checked at
    startup).
  - Fixed caps can only lower the AI's score: an empty description caps it at
    30 (`DESCRIPTION_MISSING`), a title shorter than 12 characters at 50
    (`TITLE_TOO_SHORT`), and a title of just fix, update, change, cleanup,
    misc, or wip with a description under 160 characters at 40
    (`GENERIC_TITLE`).
  - A score below the threshold is `INSUFFICIENT` and adds one
    `CONTEXT_INSUFFICIENT` trigger listing the reasons. A score equal to the
    threshold is sufficient.
  - Context is assessed only when the AI answered. Without AI, and after an AI
    failure, it is not assessed; a failure already forces review through
    `CLASSIFIER_FALLBACK`. Changes recorded before V15 stay unassessed.
- **Possible duplicates.**
  - When a change finishes processing, the worker compares it, inside the same
    transaction, with at most 500 other processed changes of the same Project
    received in the last 180 days.
  - The comparison uses character trigrams of the titles and of the content
    (description and what changed), after NFKC normalization, lower-casing, and
    collapsing other characters.
  - When both sides list changed files, the path overlap counts too:
    `0.40·title + 0.40·content + 0.20·paths`. Otherwise the score is
    `0.45·title + 0.55·content`.
  - A pair at or above `RELEASEFLOW_DUPLICATE_THRESHOLD` (default 0.82) is
    recorded with its evidence. At most the five most similar pairs are kept.
    The new change gets a `DUPLICATE_CANDIDATE` trigger for each; the earlier
    change is left alone.
- **Decisions.** Any member may confirm or dismiss a possible duplicate, once;
  a second decision is refused with `409`. A decision records who decided and
  when, and nothing else changes.

## Consequences

- Thin pull requests and likely duplicates reach a person before they reach a
  release note. The score and the similarity carry their evidence, so the
  reviewer can see why they were flagged.
- Deployments without AI behave as before for context. Duplicate detection
  works with or without AI, using the description when there is no summary.
- The comparison is one-way, from each newly processed change to earlier ones.
  Earlier changes are never re-checked, and editing a summary later does not
  re-run detection.
- These fixes differ from the earlier product:
  - the context trigger is written once;
  - a decision cannot be silently overwritten;
  - an unknown candidate is a 404;
  - the window follows the application clock.

## Amendment, 2026-12-25: an answer that cannot say what changed

- Status: Accepted
- Tracked by: [#245](https://github.com/hoangluongtran0309/ReleaseFlow/issues/245)

**What was found.** The prompt tells the AI to return an empty string for a field the input gives
nothing for. The parser refused the whole answer when that field was `what_changed`. For a pull
request titled only "fix", with no description, gpt-6-luna left it empty in three answers of three
and gpt-4.1 in one of three. The change said "AI classification failed", although the AI had
answered, and its context score and reasons were lost.

**Decision.** An answer whose `what_changed` is empty is recorded as succeeded when the change's
context is insufficient.

- **Only its context score and reasons are kept.** Nothing else in the answer decides anything: no
  category, breaking flag, security flag, proposed category, summary, or narrative is taken from
  it, and its own request for review isn't needed. An AI that can't say what changed can't say what
  kind of change it is either; the measured answers said `breaking_change: true` only because the
  prompt asks for that when unsure.
- **What the rules set stays**: their category, or Unknown, and their flags.
- **Review stays forced**, by the `CONTEXT_INSUFFICIENT` trigger.
- **The reason `NO_AI_SUMMARY` marks it**, after the AI's own reasons. It is ReleaseFlow's, like
  `DESCRIPTION_MISSING`, and is dropped from what an AI returns, so an answer never sets it.
- **With sufficient context, an empty `what_changed` is still a failure**, and so is an answer that
  is malformed anywhere else. The change then gets `CLASSIFIER_FALLBACK`, and a person can ask
  again.
- **One calculation decides whether the context is sufficient.** The parser and the merge both use
  the AI's score under the same fixed caps, taken from the whole description. The AI is sent a
  dependency update without what it quotes from upstream, so judging by what was sent could record
  a change as succeeded without forcing its review.

**The request doesn't change**, so recorded answers stay valid. Telling the AI what to answer when
there is no evidence joins the next change to the request.

**Consequences.**

- "AI classification failed" and **Retry with AI** no longer appear on such a change. Asking again
  would send the same evidence.
- `aiStatus: SUCCEEDED` no longer implies a `neutralSummary`. No migration is needed: the database
  already allowed it.
- Changes recorded as failures before this stay failures, and can still be sent again.

## Amendment, 2026-12-31: the AI is told what to answer without evidence

- Status: Accepted
- Tracked by: [#245](https://github.com/hoangluongtran0309/ReleaseFlow/issues/245)

The amendment above handles an answer that can't say what changed, and leaves the request as it was.
The request now changes for [#111](https://github.com/hoangluongtran0309/ReleaseFlow/issues/111), so
the AI is also told what to answer.

**Decision.**

- **`what_changed` is never empty.** When a change says nothing more than its title, the AI restates
  the title in one sentence and adds nothing. Any other field the input gives nothing for stays
  empty.
- **No evidence means review, not breaking.** See
  [ADR-0035's amendment](0035-evidence-bound-notes-and-audience-relevance.md#amendment-2026-12-31-a-change-with-too-little-evidence-stays-in-every-note).
- **The amendment above stays.** A model may still leave `what_changed` empty. Such an answer is
  recorded with only its score and reasons, or refused, as before.

**Consequences.** The change has a summary, narratives, and a category from the AI. Its context is
still insufficient, so a person still reviews it, and a title of fewer than three words still waits
for a person's summary before approval. It may be asked for missing narratives like any change with
a summary.
