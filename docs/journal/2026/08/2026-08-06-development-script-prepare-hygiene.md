# Development Script Prepare Separation Hygiene

Status: Open hygiene

## Finding

The normal development server uses a separately cached classpath, but
`scripts/check-phase2-ds06-playwright-render.sh` performs dependency
`publishLocal` operations in its check path, the debug server launches
top-level SBT, and no aggregate prepare/freshness manifest exists.

## Required direction

- Move required dependency publish, CAR build, and runtime-evidence work into
  one prepare entry routed through the shared serialized SBT runner.
- Keep runtime, browser/check, and debug entry points top-level-SBT-free.
- Record and validate relevant input/artifact digests before runtime.
- Preserve compile-and-restart without repeating unchanged publish/build work.

## Completion evidence

Prepare succeeds under serialization; maintained runtime/check scripts contain
no top-level SBT; current evidence runs; missing or stale evidence fails early
without implicit preparation.
