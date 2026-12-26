# ADR-0040: Restoring placeholders and identifiers in translated answers

- Status: Accepted
- Date: 2026-11-02
- Amends: [ADR-0036](0036-translation-glossary.md), for what a translation is recorded as
  once DeepL has answered
- Refers to: [ADR-0015](0015-multilingual-release-notes.md), for the translation queue and
  its cache
- Amended: 2026-11-19, for code spans; see
  [the amendment](#amendment-2026-11-19-code-spans)
- Amended: 2026-12-26, for dotted names; see
  [the amendment](#amendment-2026-12-26-dotted-names)

## Context

The 1.1.0 acceptance run translated dbvault v1.2.0 into Vietnamese with a glossary
(FINDINGS #23 in the lab). Sent with `glossary_id`, DeepL changed the letter case of every
angle-bracket placeholder in the 12 notes, all 10 of them:

- `<count>` → `<COUNT>`;
- `<backup-id>` → `<BACKUP-id>`;
- `<target-id>` → `<TARGET-id>`.

It did the same to a hyphenated name written in lowercase: `dbvault-cli` came back as
`dbvault-CLI`, beside the kept term `CLI`. The same texts sent without a glossary, or with
only the Project's `context`, come back as written, as they did on 1.0.x, which sent no
glossary. Code spans, CLI flags, environment variables, URLs, issue keys, and API paths came
back identical. The regression replay's recorded glossary answers have shown the same since
2026-10-28 (`<ID>`, `<TARGET-id>`).

A placeholder names what a reader types in its place, and `dbvault-cli` is the name of a
program: `<BACKUP-id>` and `dbvault-CLI` name something the change did not write, and
nothing in the note says they were changed.

Whatever the fix, it cannot change what is sent. The replay compares every DeepL request
byte for byte with its recordings, a translation is cached by its source text, context,
and glossary version (ADR-0036), and tag handling, which could protect a token from DeepL's
side, changes every request and was rejected for kept terms in ADR-0036.

## Decision

- **Two kinds of token are kept as the source writes them:**
  - a **placeholder**: `<`, a letter, then letters, digits, hyphens, or underscores, then
    `>`, such as `<count>`, `<backup-id>`, or `<target_id>`;
  - a **hyphenated identifier written in lowercase in the source**: letters and digits
    joined by hyphens, standing alone, such as `dbvault-cli`.

  Code spans, URLs, and paths came back intact and are not restored as such; a placeholder
  or identifier inside one is restored like any other. (Amended on 2026-11-19: code spans
  are restored as a third kind of token; see the end.)
- **A token is restored only where the translation differs from the source in letter case
  alone**, and only when the match is unambiguous: a token the source writes in more than
  one case, such as `<id>` and `<ID>`, is left as DeepL wrote it, and so is an identifier
  the source does not write in lowercase. Nothing else in the translation changes, and a
  translation with nothing to restore is kept byte for byte.
- **Restoring happens when a job succeeds**, in one pure function applied to every text of
  its output, whether DeepL just answered or the cache did. The untranslated guard keeps
  judging DeepL's raw answer, before any restore, so the requests it leads to are the ones
  sent before. The cache keeps DeepL's raw answer, so an answer cached before this record
  is repaired at the next approval that uses it, without a request.
- **A placeholder the translation lost is left lost and logged** with the release or the
  change and the language. It is not retried and does not fail the job: no request is
  added for it.
- **Requests do not change.** The request body, its batches, the input hash, the text hash,
  and the cache key are computed from the source texts exactly as before.

## Consequences

- Every DeepL request is byte-identical to one sent before this record, so the replay's
  recordings still match, and the glossary keeps being sent.
- A Vietnamese note shows each placeholder and lowercase identifier as its change wrote
  it, including notes whose translations were cached before, at their next approval.
  Published notes are not changed.
- A placeholder DeepL drops stays dropped, and only the log says so; the lab measured none.
- Only these two kinds of token are restored. A word DeepL capitalizes at the start of a
  sentence, such as `Sign-in` for a source `sign-in`, is a hyphenated lowercase identifier
  too, and gets the source's lowercase back. `{name}`, `$NAME`, or `%s` are not covered
  until one is measured to change.

## Amendment, 2026-11-19: code spans

- Status: Accepted
- Tracked by: [#107](https://github.com/hoangluongtran0309/ReleaseFlow/issues/107)

The decision above stands. A code span becomes a third kind of token a translation gets
back from its source, and the sentence saying code spans are not restored no longer holds.

**What was found.** That sentence held while every span in the lab's notes was an
identifier or a command. It does not hold for a span that holds words. The dbvault console
prints `under 1 s` and `0 s` in English in both of its languages. With those strings in code
spans in a change's headlines and bodies, the Vietnamese notes of dbvault v1.4.0 (dbvault
acceptance finding 30) have:

- `under 1 s` 6 times and `dưới 1 giây` 5 times;
- `0 giây` for `0 s` 3 times out of 3;
- both forms in one item: the Contributor headline keeps `under 1 s`, and its body has
  `dưới 1 giây`.

A code span tells a reader to type or look for exactly that text. A translated span names
something the product never prints, and nothing in the note says it was changed.

**Decision.**

- **A code span is the text between a backtick and the next one**, as `UntranslatedGuard`
  already reads it. Its text is what lies between the two backticks.
- **A text that this reading would misread gets no span back.** A fenced code block, a
  double-backtick span, or an odd number of backticks in the source or the translation
  would pair backticks that do not belong together. Such a text keeps its spans as DeepL
  wrote them, and is not logged as unpaired. Its placeholders and identifiers are still
  restored.
- **A span of the translation whose text the source writes is kept as it is**, whether the
  source writes that text inside a span or not. DeepL sometimes adds a span around a word
  the source writes bare, such as `bigserial` or `--target-id`. Such a span names what the
  source names, so it stays. (Confirmed on 2026-12-26; see the end.)
- **The source's spans are matched occurrence by occurrence.** Walking the source's spans in
  order, each one whose exact text the translation still holds as a span, and that no earlier
  source span has used, is held. The translation's spans that are neither kept nor held are
  its translated spans. The source's spans that are not held are its lost spans.
- **Translated spans are paired with lost spans in order, and each gets its source text
  back**, but only when there are as many translated spans as lost spans. Otherwise nothing
  is restored in that text, and the text is logged with the release or the change, the
  text's key, the language, and the two counts. The log never holds the spans' text. It is
  not retried and does not fail the job, as a lost placeholder is not.
- **Spans are restored first.** Placeholders and lowercase identifiers are then restored as
  above, outside the spans and inside the ones the translation kept. A placeholder inside a
  restored span comes back with its span, as the source wrote it. (Amended on 2026-12-26:
  letter case is restored first; see the end.)
- **Nothing outside a span changes**, and a translation with nothing to restore is kept byte
  for byte.
- **The rest of this record holds for spans unchanged.** The restore runs when a job
  succeeds, in the same pure function, on every text of its output, whether DeepL just
  answered or the cache did. The untranslated guard judges DeepL's raw answer. The cache
  keeps the raw answer, so an answer cached before this amendment is repaired at the next
  approval that uses it, without a request. The request body, its batches, the input hash,
  the text hash, and the cache key do not change.

**Quoted text is not protected.** In dbvault v1.4.1's Support · vi note, one body turned
'limit' into 'giới hạn' and the 'error' field into 'lỗi', while the same note's headline and
the other Vietnamese notes kept them. But quotes hold names and ordinary words alike, and
nothing in the text tells them apart. Giving quoted text back would undo correct
translations, such as a quoted label of the Vietnamese console. Instead:

- `docs/release-notes.md` and its Vietnamese translation say that a code span keeps a name
  as written and quoted text is translated, so a person editing a summary writes the code
  span, not the quotes.
- Asking the AI to put field names, parameters, and literal interface strings in code spans
  would change every classification request. That is left to 1.4.0, beside dbvault
  acceptance finding 32.

**Known limits.**

- **Two spans DeepL both reorders and translates get each other's text.** Pairing is by
  position, and nothing in a translated span says which source span it came from. A
  stricter rule, restoring only when exactly one span is lost, would leave unrepaired the
  case the lab showed: one text with both `under 1 s` and `0 s` translated. A test pins
  this swap, so the limit cannot change unnoticed.
- **A span DeepL translates into text the source also writes is kept.** It counts as a span
  around a source word. Into Vietnamese, from English, this has not been seen.

**Consequences.**

- A Vietnamese note shows each code span as its change wrote it, including notes whose
  translations were cached before, at their next approval. Published notes are not
  changed. Correcting them is
  [#87](https://github.com/hoangluongtran0309/ReleaseFlow/issues/87): its rendering again
  repairs answers as this record does, so it applies this too.
- Every DeepL request stays byte-identical, so the replay's recordings still match.
- `golden/dbvault/1.2.0-dev` is unchanged. Of its 331 DeepL answers, 7 hold a code span.
  In 5, the spans are the source's own. In the other 2, DeepL added a span around a word the
  source writes bare (`bigserial`, `--target-id`), which is kept. Nothing is restored, and
  `GoldenReleaseNotesIntegrationTest` passes on its current package.
- rf-regression set v4's Vietnamese notes of dbvault v1.4.0 would render differently. How
  its fixtures change is decided in the dbvault workspace.
- The release summary is plain text by design and has no code spans (dbvault acceptance
  finding 33), so it is not affected.
- **The tests:**
  - unit tests:
    - a kept span;
    - one translated span restored;
    - two translated spans in one text, both restored in order;
    - two spans DeepL reordered and translated, which get each other's text;
    - a span DeepL added around a bare source word, kept;
    - unequal counts, left as written and logged without the text;
    - a fenced code block, and a double-backtick span, each kept as DeepL wrote it or
      restored correctly, never broken;
    - a placeholder inside a translated span;
    - a translation with nothing to restore, kept byte for byte;
  - a DeepL stub test showing that the request body, the input hash, and the cache key are
    unchanged;
  - the golden test on its current package.

## Amendment, 2026-12-26: dotted names

- Status: Accepted
- Tracked by: [#240](https://github.com/hoangluongtran0309/ReleaseFlow/issues/240)

The decisions above stand. A dotted name becomes a fourth kind of token a translation gets back
from its source, and letter case is restored before spans.

**What was found.** dbvault v1.6.0's English notes say "set allow-plain-http=true in
cli.properties or DBVAULT_ALLOW_PLAIN_HTTP=true in the environment", with no code span. The
glossary keeps the term `CLI`. In three Vietnamese notes (dbvault acceptance finding 51), DeepL:

- wrote the file as `CLI.properties`: four times in a span, and once bare, in "trong tệp
  CLI.properties". On Linux that is another file. The first decision's identifiers have hyphens,
  so nothing covered it;
- put spans around all three names. `CLI.properties` was not the source's text, so it counted as
  a translated span with no lost one to pair with, and was logged as unpaired.

DeepL's spans are not new. In the 1,503 distinct answers recorded for dbvault, 13 have a span
around text the source writes bare: `--target-id`, `bigserial`, `gunzip`, `server=`,
`authenticationDatabase`, `getFireTimeAfter`, `java.time`, and `ClientBinaries.require`. None of
the 1,503 has a dotted name in another letter case.

**Decision.**

- **A span DeepL adds around text the source writes stays**, as decided on 2026-11-19. Taking it
  off would make the translation's formatting follow the source's, and was considered. It stays
  because:
  - every one found stands around a technical name, where
    [#113](https://github.com/hoangluongtran0309/ReleaseFlow/issues/113) wants a code span in the
    source too;
  - Notion turns a bare name such as `cli.properties` into a link, and only a code span prevents
    it ([ADR-0024](0024-notion-and-confluence-actions.md));
  - the span names what the source names, so it misleads nobody.
- **A dotted name is letters, digits, hyphens, or underscores joined by dots**, such as
  `cli.properties`, `README.md`, or `java.time`: bare, in a span, or in a path. The dot that ends
  a sentence is not part of it.
- **It gets the source's letter case back, whatever that case is**: `README.md` as well as
  `cli.properties`. A name the source writes in more than one letter case is left as DeepL wrote
  it.
- **Letter case is restored first, then spans.** A span that differs from the source's words in
  letter case alone is then a kept span, not a translated one, so it no longer stops the text's
  other spans from being paired, and is no longer logged.
- **Nothing else is added.** Paths, variable names, and camelCase names came back with their
  letter case in every recorded answer. Plain words are never restored: DeepL rightly writes
  `Docker` for `docker` and `Maven` for `maven`, and a rule for every word would have changed 100
  of the 1,503 answers.
- **A finished translation is restored whenever it is read**, not only when it is recorded.
  Approving the same texts of the same change again reuses the finished job, so what an earlier
  version recorded, `CLI.properties` included, is corrected at that approval without a request.
  `TranslationJob.state()` does it, the only reader of the stored output, and the stored row does
  not change.
- **The rest of this record holds unchanged**: the restore is the same pure function, the
  guard judges and the cache keeps DeepL's raw answer, and the request body, its batches, the
  input hash, the text hash, and the cache key do not change.

**Known limits.**

- A Vietnamese note can have code spans its English twin does not have.
- A fixed glossary target that differs from its term only in a dotted name's letter case is
  undone, as one that differs only in a lowercase identifier's already is.

**Consequences.**

- The 1,503 recorded answers are restored exactly as before, so no golden package and no
  recording changes.
- Published notes are not changed, nor is an approved release's note until it is written again.
- **The tests:**
  - unit tests:
    - v1.6.0's sentence: the file name's letter case back, the three spans kept, and nothing
      unpaired;
    - a dotted name bare, in a span, and in a path;
    - a name the source writes in two letter cases, left as written;
    - `Docker` for `docker`, left as written;
    - the same result when the restore runs twice;
    - a span DeepL added around `bigserial`, kept, as before;
  - a DeepL stub test showing that the request, the input hash, and the cache key are unchanged,
    and that a cached answer is repaired without a request;
  - an integration test in which a finished job holds what an earlier version recorded, and
    approving the same change again corrects the note without a request;
  - the golden tests on their current packages.
