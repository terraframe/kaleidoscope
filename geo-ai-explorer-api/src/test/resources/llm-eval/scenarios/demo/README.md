# Demo scenarios

One YAML file per demo script, written step by step as the presenter types
it. Demo scenarios have a pass-rate threshold of 100%: a demo has to work
every time.

Give every number the demo shows a `numbers` check backed by a reference
query in `../../references/`, so the scenario fails if the agent gets a
number wrong, not only if it errors. See `../../README.md` for the format.
