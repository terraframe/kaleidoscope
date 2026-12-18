# Report section writer evaluation

Asks the **real** report section writer (`BedrockService.report`, through
`ReportService.generateSection`, retries included) to write sections from
fixed facts, and reports how often each section passes its checks. It catches
sections that invent figures, copy figures from the template's example (which
describes another project), skip the facts they were given, ask the reader
questions, or ignore the user's notes.

Code: `src/test/java/net/geoprism/geoai/explorer/eval/section/` and
`eval/LlmEvalReportTest.java`. It shares the chat evaluation's settings,
transcripts, cost limit and report format: see `../README.md`.

## Running it

Excluded from `mvn test`; it needs the same AWS access and config file as the
chat evaluation (`../README.md`, Configuration), and costs money per run.

```bash
# smoke: capability scenarios, once each
mvn -pl geo-ai-explorer-api test -Pllm-eval -Dtest=LlmEvalReportTest -Deval.tier=smoke

# full: every scenario at its usual repetitions
mvn -pl geo-ai-explorer-api test -Pllm-eval -Dtest=LlmEvalReportTest

# some scenarios (comma-separated globs on the scenario id)
mvn -pl geo-ai-explorer-api test -Pllm-eval -Dtest=LlmEvalReportTest -Deval.report.scenarios='capability/ned-*'

# another model
mvn -pl geo-ai-explorer-api test -Pllm-eval -Dtest=LlmEvalReportTest -Deval.model=us.openai.gpt-5.6-terra

# re-score a saved run after changing checks or expectations (no model calls)
mvn -pl geo-ai-explorer-api test -Pllm-eval -Dtest=LlmEvalReportReplayTest \
  -Deval.report.replay=geo-ai-explorer-api/target/llm-eval/<run folder>
```

Without `-Dtest`, `-Pllm-eval` runs this and the chat evaluation together.
`-Deval.report.scenarios` selects section scenarios and `-Deval.scenarios`
chat scenarios, so one run can narrow both.

The report goes to `target/llm-eval/<timestamp>-live-report-<model>/`, in the
chat evaluation's format: `summary.md/html/json`, and
`runs/<scenario>/<n>.json` with the section, the writer's raw text, every
model round and every tool call. `scripts/llm-eval/diff-runs.py` compares two
runs.

## Writing scenarios

One YAML file per section request in `sections/<category>/<name>.yaml`. The
id is the path without `.yaml`, e.g. `capability/ned-net-benefits`.
Categories, thresholds and repetitions are the chat evaluation's (`capability`
gated at 90% over 5 runs; `repro` and `stress` report only).

```yaml
description: What this tests and why.          # required
tags: [capability, ned]                        # optional
passRate: 0.9                                  # optional; overrides the category's
repetitions: 10                                # optional
template: PLAN_EVAL                            # the report template's id
section: National Economic Development (NED) Analysis   # exactly as the template names it
facts: upper-guadalupe                         # facts/<name>.yaml
use: [alternative-economics]                   # the facts assigned to the section, by key
notes: Refer to Valley Water as the sponsor.   # optional: the user's notes for the section
expect:                                        # all optional
  factsUsed: [alternative-economics]  # facts at least one of whose figures must appear (left out: every fact in use; []: none)
  values: [15.6, 3.294]               # figures the section must state, e.g. worked out from the facts
  mentions: [Valley Water]            # all must appear (case and spacing ignored)
  mentionsAny: [Combination Plan, 8b] # at least one must appear
  notMentions: [HEC-FDA]              # none may appear
  toolCalled: [get_fact]
  toolNotCalled: [list_projects]
  judge: A rubric for the judge model.
  maxSeconds: 180
```

A `values` figure matches when the section shows it within its own rounding
("3.3" matches 3.294), in the facts' units or scaled ("$15.6M" and "15.6
million" match 15.6 and 15,600,000).

`mvn test` validates every scenario and fixture (`SectionScenarioFilesTest`):
unknown keys, unknown templates, sections, fixtures, facts and tools,
`values` that don't come from the facts, and facts that clash with the
example (below) all fail the build.

## Fact fixtures

`facts/<name>.yaml` is one project and its facts, keyed by the names scenarios
use. Each fact has a `name`, `description` and `text`, as a user would save
them from a chat answer, and optionally `statements` (SPARQL). Before the
first run, every fixture is saved to the in-memory database, which is where
the section request's facts come from. BedrockService puts the project, the
template's context, the section and the assigned facts' text in the request;
the writer's tools (`get_fact`, `list_facts`...) read the same database, but
it needs none of them.

**Keep the facts' figures out of the template's example.** The examples
describe the same river as the fixtures. A section that copies the example is
caught by figures no fact states, so a fact that states an example figure
hides that figure, and an expected `values` figure that is in the example
can't be told from a copy. `SectionScenarioFilesTest` fails on both, for each
scenario's section; a 50-year period of analysis is the one figure allowed to
be shared.

## Checks

Every section gets the protocol and grounding checks; the scenario adds the
rest. A section passes when no protocol or data check fails.

| Check | Fails when | Warns when |
| --- | --- | --- |
| `final-message` | Every attempt failed (after ReportService's 3), or the section was blank | |
| `no-leaked-tool-call` | The section is a tool's JSON input | An attempt ended in tool input |
| `heading` | The section doesn't start with a heading naming the section (bold and numbering allowed) | |
| `no-preamble` | | The writer wrote text before the heading, which BedrockService dropped |
| `no-questions` | The section asks the reader something ("Would you like…?", any question) | |
| `no-refusal` | The writer said it is unable to help | |
| `tool-rounds` | The tool round limit was hit | An earlier attempt hit it |
| `tool-errors` | | A tool call failed |
| `first-attempt` | | ReportService had to retry the section |
| `latency` | The section took longer than `maxSeconds` (default 180) | |
| `no-example-numbers` | A figure is in the section's example and no fact states it | |
| `numbers-grounded` | A figure comes from none of: the facts given, the notes, the template's text other than the example, or the sum, difference, ratio, percentage etc. of two figures of the facts and notes | |
| `facts-used` | A fact in `factsUsed` shows none of its figures | |
| `values`, `mentions`, `mentions-any`, `not-mentions` | As in the scenario | |
| `tool-called:<t>`, `tool-not-called:<t>` | The tool was (not) called in the attempt that wrote the section | |
| `judge` | The judge model says the rubric isn't met (only blocks if `EvalSettings.JUDGE_BLOCKING`) | |

Figures are numbers with two or more digits, a separator or a decimal point;
years and single digits are left alone. Numbering that isn't data is ignored:
"Table 21", "Figure 3", "Appendix B-2", and the number of a heading. Facts of
the project that weren't given to the section are not sources: the writer
must use only what it was given.

Judge checks are off, as in the chat evaluation (`EvalSettings.JUDGE_MODEL_ID`
is blank); rubrics are reported as skipped.

### The production guard

`BedrockService.report` rejects a section with a figure no fact explains, by
the same rules as `numbers-grounded` (`SectionNumbers`, in main code), and
ReportService retries it with a note naming the figures. So a
`numbers-grounded` failure here is rare: the guard catches it first, and it
shows as a `first-attempt` warning, with the rejected figures as attempt 1's
error in the transcript. A section rejected on every attempt fails
`final-message`. `no-example-numbers` is stricter than the guard (a copied
example figure fails even when two fact figures explain it), so it can still
fail.

How a number is read is the same for chat answers and sections
(`UngroundedNumbers`): which forms are figures ("$15.3M", "84.", "12ft"),
which are codes ("Alternative 12B", "I-35", "HEC-FDA version 2.0") and which
restatements count as grounded. `NumberFormatsTest` lists every case as a
row; add a row for any new way of writing a number before changing the rules.

## Known limits

- **Derived figures are generous.** Any sum, difference, ratio or percentage of
  two fact figures counts as grounded. A section given many figures can
  explain a small invented number by chance, so `numbers-grounded` is
  strongest for large or precise figures. `no-example-numbers` doesn't accept
  derivations for this reason.
- **The template's text is a source.** A figure the template's references
  state (e.g. 33 in "33 CFR Part 234") is grounded even when the writer copied
  it from the example (33 encampments).
- `no-questions` is a pattern match; a heading phrased as a question fails it.
