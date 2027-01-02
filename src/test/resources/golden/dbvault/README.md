# Golden release notes: dbvault

`GoldenReleaseNotesIntegrationTest` approves five real releases of dbvault, the project
ReleaseFlow is tested against end to end, and compares every note it writes, English and
Vietnamese, byte for byte with the note the workspace's render wrote from the same inputs.

`1.2.0-dev/` is the package the dbvault workspace generated for #19 (ADR-0041), copied here
unchanged: its own `README.md` says what each file holds and where it came from, and
`MANIFEST.sha256` lists the sha256 of every file. The test checks the manifest before it
starts, so a file changed here fails it.

`1.4.0-revisions/` is the second package, for ADR-0046 (#87), copied here unchanged too.
`GoldenRevisionsIntegrationTest` approves v1.2.0 from it, puts each note back as 1.1.0-rc.2
published it, publishes the release, and renders each Vietnamese note again: each must be
the package's revision 2, byte for byte, with no DeepL request. Set `v2` holds no Project
context and no glossary, so the jobs approval writes have neither, and the cache they leave
is what rendering again reads (ADR-0046, amended 2026-11-20).

`1.4.0-revisions-r3/` is the third, for the correction run (#87's fifth pull request), copied
here unchanged beside the second, which stays as it is. It holds the second's 24 files byte for
byte, plus `revision-3/v1.2.0/end_user.vi.md`, made from revision 2 by the one edit
`revision-3.json` records, and that file's reasons: the revision's own, and the one the
correction run is delivered with. `GoldenCorrectionRunIntegrationTest` pins the package's
`MANIFEST.sha256` itself, renders `end_user`/vi again as revision 2, saves revision 3 by hand
with its reason, and delivers a correction run to the public changelog with the run's reason:
the entry's revision 2 must be revision 3's text byte for byte, with that reason exactly.

`1.6.0-dev-cli-18/` is the fourth, for a brief change with a conditional migration step (#239),
copied here unchanged: release v1.6.0, whose one change is dbvault-cli !18. `GoldenBriefStepIntegrationTest`
approves it with AI off and the package's 18 DeepL answers, and compares its 12 notes byte for byte.
The shipped end-user and operator templates print the step in their brief item. `dba` is the control:
its template, written by an administrator, keeps the step inside `{{^brief}}`, so its note has none.
The package's own README describes the rest.

`1.6.0-dev-term-check/` is the fifth, for the term check (#112, ADR-0049), copied here unchanged: the
first answer gpt-6-luna gave for v1.4.0 and the first for v0.2.0, each with the request that was sent and
the result ReleaseFlow made of it, and the glossary of that day. `GoldenTermCheckIntegrationTest` builds
each request again from its texts and compares its body byte for byte, then reads the answer and compares
the result. A change to the term check's prompt, schema, or request fails it, and then needs new answers.

**These files come from the dbvault workspace and are refreshed only from there.** Never
edit a snapshot, an input, or a recorded DeepL answer by hand, and never update a snapshot
to make the test pass. When a note changes on purpose, the workspace renders it again and
generates a new package, which replaces this directory as a whole.

## Reads at review (ADR-0041)

Requesting a release's review reads each linked issue again. The test drives that read
against answers the workspace recorded, as it drives DeepL, so it never asks today's trackers
and stays deterministic. A package provides them in `trackers/review-reads.jsonl`, one JSON
object per line: each issue's status when the release was reviewed, taken from the captured
Jira changelog and Linear history. The package's own README says how each one was derived.

```json
{"release": "v0.2.0", "tracker": "JIRA", "key": "DBV-16", "title": "…", "type": "Story", "status": "In Progress", "category": "indeterminate"}
{"release": "v0.2.0", "tracker": "LINEAR", "key": "OPS-7", "title": "…", "status": "Done", "category": "completed"}
```

`category` is the tracker's own: Jira's status category key (`new`, `indeterminate`,
`done`) or Linear's state type (`backlog`, `unstarted`, `started`, `completed`,
`canceled`). Each release needs an answer for every linked issue of its changes; one without
an answer fails the test. A package without the file reads nothing.

## Links made at intake (ADR-0041)

The test stores each change from its captured `record` and never runs the enricher, so a link
ADR-0041 makes at intake, from a head branch, a key followed by a word, or a Linear
identifier, is not in the record. A change whose links the render made differently also
carries `linkedIssuesReplayed` and `linkedContextStatusReplayed` in `inputs/changes.json`,
beside its unchanged `record`; the test stores those when present, so its notes show the
links the render's notes show (`#21` → DBV-12, `#36` → OPS-8, `#48` → OPS-13).
