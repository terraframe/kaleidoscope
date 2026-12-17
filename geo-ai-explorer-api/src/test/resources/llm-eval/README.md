# LLM evaluation suite

Sends scripted conversations to the **real** chat harness and model, runs the
model's tool calls against an **in-memory copy of the SPN graph**, and reports
how often each conversation succeeds. It exists to reproduce and measure the
agent's reliability problems (empty final messages, leaked tool calls, wrong
numbers) and to check demo scripts before a demo.

Code: `src/test/java/net/geoprism/geoai/explorer/eval/`. Settings are
constants in `EvalSettings.java`.

The report section writer has its own scenarios, which share this suite's
settings, transcripts and report format: see `report/README.md`
(`LlmEvalReportTest`).

The runner calls `ChatService.prompt` the way the UI does: every turn runs in
a fresh harness session and is sent the conversation so far as history, so
the model's own earlier answers become the history for later turns. Runs share
no state, which is what lets scenarios run in parallel.

## Running it

The suite is excluded from `mvn test`. It needs AWS access to the chat
harness and costs money per run.

```bash
# smoke: demo and capability scenarios, once each (a few minutes)
mvn -pl geo-ai-explorer-api test -Pllm-eval -Deval.tier=smoke

# full: everything at its usual repetitions
mvn -pl geo-ai-explorer-api test -Pllm-eval

# another model (default: openai.gpt-oss-120b-1:0)
mvn -pl geo-ai-explorer-api test -Pllm-eval -Deval.tier=smoke -Deval.model=us.openai.gpt-5.6-terra

# some scenarios (comma-separated globs on the scenario id)
mvn -pl geo-ai-explorer-api test -Pllm-eval -Deval.scenarios='demo/*,repro/justin-*'

# re-score a saved run after changing checks or expectations (no model calls)
mvn -pl geo-ai-explorer-api test -Pllm-eval -Deval.replay=geo-ai-explorer-api/target/llm-eval/<run folder>

# compare two runs, e.g. two models or before/after a prompt change
scripts/llm-eval/diff-runs.py <old run folder> <new run folder>
```

Scenarios run 8 at a time (`EvalSettings.PARALLELISM`, or
`-Deval.parallelism=N`; lower it if Bedrock throttles). A scenario stops
early once its threshold is out of reach: a demo scenario stops at its first
failed run, and the remaining runs are reported as not run.

### Models and cost

The suite runs two models, and refuses any other before making a call:

| Model | Input | Output | Cache read | Cache write |
| --- | --- | --- | --- | --- |
| `openai.gpt-oss-120b-1:0` (default) | $0.15 | $0.60 | - | - |
| `us.openai.gpt-5.6-terra` | $2.20 | $13.20 | $0.22 | $2.75 |

USD per million tokens, standard on-demand in us-west-2, from the AWS Price
List API on 2026-12-08 (`ModelPricing.java` has the commands to refresh
them). The report's cost is the tokens Bedrock reported, of each kind, times
these prices. It leaves out AgentCore runtime charges. Another model needs
its prices added to `ModelPricing`; a harness outside us-west-2 is refused.

Each scenario is one JUnit test. It fails when its pass rate is below its
threshold. The report is written to
`geo-ai-explorer-api/target/llm-eval/<timestamp>-live-<model>/`:

| File | Contents |
| --- | --- |
| `summary.md`, `summary.html` | Total estimated cost and tokens by kind, then one row per scenario: result, pass rate, threshold, flaky turns, the turn that fails most, failure types, latency, cost |
| `summary.json` | The same, for `diff-runs.py` |
| `runs/<scenario>/<n>.json` | Full transcript of one run: every turn, every retry, every model round with its stop reason and tokens, every tool call with its SPARQL and result |

## Configuration

Harness settings come from the first of these that exists (relative to
`geo-ai-explorer-api/`). Only `bedrock.*` and `aws.*` keys are read.

1. `-Deval.config=<file>`
2. `llm-eval.properties` (git-ignored)
3. `src/main/resources/application.properties` (your local dev config)

```properties
bedrock.chat.agent.harnessArn=arn:aws:bedrock-agentcore:...
bedrock.chat.agent.harnessEndpoint=DEFAULT
aws.region=us-west-2
# optional; otherwise the default AWS credentials chain is used
aws.accessKeyId=
aws.secretAccessKey=
```

Environment variables such as `BEDROCK_CHAT_AGENT_HARNESSARN` work too. The
model is always `-Deval.model` or `EvalSettings.DEFAULT_MODEL_ID`, whatever
the config file says.

## Test data

The suite loads `data/spn-sample.nq.gz` and checks it against
`data/spn-sample.manifest.json`. Both are committed. The sample is about
0.9 MB: 10% of the SPN's land parcels, chosen by a hash of their IRIs, with
the structures in them, plus every other object (the study area, flood
scenarios, creeks, roads, lakes, occupancy types). Geometry is reduced to a
point at each shape's first coordinate. Expected values come from the
reference queries run against whatever data is loaded, so a sample is
self-consistent.

To refresh the sample from a Jena/Fuseki dataset, such as one the registry's
Jena synchronization fills:

```bash
scripts/llm-eval/export-spn.sh --sample http://<host>:3030/<dataset>
```

The sample misses what only shows at full scale, such as a query that is
slow or times out on the whole graph. To run against the full data, export
it (written to `data/spn.nq.gz`, git-ignored) and point the suite at it:

```bash
scripts/llm-eval/export-spn.sh http://<host>:3030/<dataset>
mvn -pl geo-ai-explorer-api test -Pllm-eval \
  -Deval.dataset=src/test/resources/llm-eval/data/spn.nq.gz
```

`-Deval.dataset=<file>` takes N-Quads, TriG, N-Triples or Turtle, optionally
`.gz`.

After refreshing the data, run a replay of a recent run to see which expected
values changed: reference queries compute expectations from the data, so new
data can change what counts as correct.

Unit tests use `sample/sample.trig`, a small made-up graph in the SPN's shape.

`name_resolution` normally needs Jena's Lucene text index. The suite
replaces `text:query` with a simple word-match stand-in (`TextQueryPF`), so
name-resolution ranking can differ slightly from production.

## Writing scenarios

One YAML file per conversation in `scenarios/<category>/<name>.yaml`. The id
is the path without `.yaml`, e.g. `repro/justin-population`.

| Category | Purpose | Default threshold | Repetitions |
| --- | --- | --- | --- |
| `demo` | Demo scripts, step by step | 100% | 5 |
| `capability` | One feature each | 90% | 5 |
| `repro` | Failures seen in real sessions | report only | 3 |
| `stress` | Long or awkward conversations | report only | 3 |

The `smoke` tier runs every selected scenario once.

Raise a `repro` or `stress` scenario's threshold (`passRate:`) once it passes
reliably, so it guards against regressions.

```yaml
description: What this conversation tests and why.   # required
tags: [repro, empty-final-message]                     # optional
passRate: 0.9        # optional; overrides the category threshold
repetitions: 10      # optional; overrides the category's repetitions
turns:
  - user: What study areas are available?
    assistant: The available study area is Upper Guadalupe River.   # pinned: see below
  - user: What flood scenarios are available?
    expect:
      mentions: ["no mitigation", "combo plan"]   # case and spacing ignored
  - user: How many structures are at risk in the combo plan scenario?
    expect:
      toolCalled: query                  # or a list; also toolNotCalled
      sparqlValid: true                  # the last query parses and returns rows
      numbers:
        ref: structures-at-risk-by-scenario   # references/<ref>.rq
        columns: [structureCount]        # numeric columns to expect (left out: all; []: none)
        orColumns: [totalValue]          # or these instead, e.g. a total instead of its parts
        textColumns: []                  # string columns to expect, e.g. a label
        where: { scenarioCode: "2" }     # only these rows
        limit: 1                         # only the first N rows
        tolerance: 0.005                 # fraction of the value (default 0.005)
        match: all                       # all (default) or any
      judge: Says which scenario puts fewer structures at risk.
      maxSeconds: 60                     # overrides EvalSettings.MAX_TURN_SECONDS
      mapStatement: true                 # true: must be mappable; false: must not be
      mapObjects: [structures-risk-differs-by-scenario]   # references/<ref>.rq: the map statement must return exactly the ?uri values of one of them
      ambiguous: false                   # true: must ask which object the user meant; false: must answer
```

### Pinned turns

A turn with an `assistant:` reply is not sent to the model: the user text and
that reply only become history for the later turns, and the turn has no
checks. Use it to reach a late turn that fails without paying for the turns
before it, e.g. turn 8 of `repro/justin-population`. Take the replies from a
real run (`runs/<scenario>/<n>.json`, each turn's `content`), not made-up
text, so the history matches what the model really writes. The last turn
can't be pinned.

Keep `stress` scenarios unpinned: what they test is the model's own replies
building up.

`mvn test` validates every scenario file (`ScenarioFilesTest`): unknown keys,
unknown tools, missing reference queries, and `numbers` filters that find no
values in the sample data all fail the build.

### Reference queries

A reference query in `references/<name>.rq` computes the right answer from
the test data, so expectations follow the data instead of hard-coding numbers.
It must read from `FROM <https://spn.geoprism.net/spn>`. Name the result
columns clearly; scenarios pick values by column name.

## Checks

Every turn gets the protocol checks. Data and judge checks run when the
scenario asks for them. A turn passes when no protocol or data check fails.
A run passes when every turn passes.

| Check | Fails when | Warns when |
| --- | --- | --- |
| `final-message` | An error reached the user, or the answer was blank | |
| `no-leaked-tool-call` | The answer is tool input (`{"sparql": ...}`) or a bare SPARQL query | An earlier attempt leaked |
| `format-valid` | The final text isn't in the response format: no `ANSWER` section (sectioned format, gpt-oss), or not a `PromptResponse` object (JSON format) | An earlier attempt failed this way |
| `no-reasoning-leak` | | The parser dropped reasoning written before the `ANSWER` section (the user doesn't see it) |
| `no-handle-leak` | The answer still contains a `loc:N` handle | |
| `tool-rounds` | The 10-round tool limit was hit | An earlier attempt hit it |
| `grounded-numbers` | Every attempt answered without running any tool, with numbers that come from nowhere (not the conversation, the question or the prompt) | An earlier attempt was rejected for it |
| `tool-errors` | | A tool call failed (the model may recover) |
| `first-attempt` | | It succeeded only after a ChatService retry ("flaky") |
| `no-refusal` | The answer says it is unable to assist | |
| `latency` | The turn took longer than the limit | |
| `tool-called:<t>`, `tool-not-called:<t>` | The tool was (not) called in the final attempt | |
| `mentions` | A listed string is missing | |
| `numbers:<ref>` | An expected value is missing from the answer | |
| `sparql-valid` | The turn's last query doesn't parse, failed, or returned no rows | A problem with an earlier query the model recovered from |
| `map-statement` | `mapStatement: true` and the answer has no valid map statement, or `false` and it has one | |
| `map-objects` | The map statement, run on the test data the way the map runs it (only `?uri ?type ?code ?label ?wkt` kept), doesn't return exactly the `?uri` values of one of the `mapObjects` reference queries, or fails | |
| `ambiguous` | `ambiguous: true` and the answer doesn't ask the user to choose (the response's ambiguous flag), or `false` and it does | |
| `judge` | The judge model says the rubric isn't met (only blocks if `EvalSettings.JUDGE_BLOCKING`) | |

A number in the answer matches an expected value when it is within the
tolerance, or within the rounding the answer itself shows ("$3.97 billion"
matches 3,971,732,216.82; "$3 billion" doesn't).

Failed turns are grouped in the report by failure type: the first failed
check, with `final-message` failures split into `empty-final-message`,
`tool-round-limit`, `format-invalid`, `timeout` and `error`. An empty final
message's error lists the stop reason of every model round (e.g.
`max_tokens`: the 4096-token output cap was reached).

Judge checks are off: `EvalSettings.JUDGE_MODEL_ID` is blank, because the
only model available is the one under test. Scenarios may still carry
`judge:` rubrics; they're reported as skipped.
