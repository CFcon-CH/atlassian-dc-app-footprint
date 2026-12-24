# Contributing

Thanks for looking. This repository holds two self-contained ScriptRunner endpoints, so
the contribution rules are unusual in a few places. Please read the two hard rules before
opening a pull request.

## Two hard rules

**1. A failed read is never rendered as a measured zero.**

If a count cannot be taken, the report must say so at that cell. `n/m`, `err` or `off`,
never a `0` that a reader will mistake for evidence of absence. Partial results are marked
and are lower bounds, not estimates. A pull request that turns a suppressed exception into
a plausible-looking number will be rejected no matter how much cleaner the code reads.

The reason is simple: these reports are used to decide whether an app can be removed. A
false zero is not a cosmetic bug, it is a wrong answer to an expensive question.

**2. No call and no write the administrator did not ask for.**

Both endpoints are audit instruments. Producing a report must not create, modify or
delete configuration, and must not open a network connection to anything.

The one write that exists is the Confluence page export, and it stays bound to its rules:
an explicit request, a single page, a marker that prevents overwriting a foreign page,
and no write at all when the existing page cannot be read.

The Jira endpoint's export is the only place a call leaves the instance, because
Confluence is a separate instance there. It stays bound too: an application link the
administrator already configured, chosen by them, contacted only after they open the
export. A contribution that makes a call outside this path, or that makes any call while
a report is merely being rendered, is out of scope.

## Practical constraints

Each deployed script is a single file and has no extra source dependencies at runtime.
Edit the canonical units listed in `tools/standalone-plan.json`; that ordered recipe
assembles them and records a source origin per line. The Jira and Confluence files at
their historical endpoint paths are now source fragments, **not installable scripts**.
Use the published release assets for installation.
Do not commit a generated standalone script. CI builds and checks the exact release
bytes; an intentional change to those bytes must update the frozen hashes after checking
the behavior and the complete artifact diff.

Keep the Jira script **javax / jakarta neutral**. It must not gain a `javax.*` or
`jakarta.*` import. The JAX-RS `Response` class is resolved at runtime for exactly this
reason, so that one file runs on ScriptRunner 8.x through 10.x and later.

Keep comments and identifiers in English.

## Before opening a pull request

1. Run the parse check. It compiles the file to the CONVERSION phase, which catches syntax
   errors without needing Jira or Confluence on the classpath:

   ```bash
   GROOVY_CP=/path/to/groovy-3.0.21.jar bash tools/parse-standalone.sh
   ```

   A green run prints `PARSE OK`.

2. Run the offline test suite if you touched the Jira script. See
   [`jira/tests/README.md`](jira/tests/README.md) and
   [`confluence/tests/README.md`](confluence/tests/README.md).

3. Say in the pull request which instance you tested against, including the product
   version and the ScriptRunner version. "Builds fine" is not a test result for a script
   whose entire purpose is measurement.

4. If your change alters what a number means, update the counting semantics section of the
   README in the same pull request. A stale explanation of a number is worse than no
   explanation.

### Offline Groovy coverage

With the CI Groovy classpath in `GROOVY_CP`, JDK 17, and the JaCoCo 0.8.13 runtime
agent and CLI, run from the root of a Git checkout:

```bash
bash tools/run-groovy-coverage.sh "$(mktemp -d)" /path/to/agent.jar /path/to/cli.jar groovy-coverage.xml
```

JaCoCo measures covered and missed lines and branches in the offline cuts. These
retain the assembled endpoint basenames and line numbers, blank platform-dependent
sections, and append a test harness that does not count as production code. Shared
classes are compiled once and reported after unioning both suites' raw JaCoCo probes.
The executable-line extractor is also measured by JaCoCo, during its own tests and
when it processes the real sources. The generic Sonar report maps those measurements
back to the canonical source files.

When a platform compilation is available, `report PRODUCT --platform-report platform.xml`
accepts its JaCoCo XML alongside the offline XML on stdin and the required executable-line
list. An actual measurement replaces the syntax-tree fallback for that canonical line only.
If both compilations measure the same line, the offline counters are retained: branch counts
from different bytecode cannot be combined safely. The runner does not build or pass a
platform report for Jira or Confluence yet.

The registry probe is measured whole. `tools/run-probe-coverage.sh` compiles it once and
calls its registered endpoint (`tests/platform/registry-probe.tests.groovy`) on the SAL,
JAX-RS, Jersey and H2 jars that Confluence 9.2 and 10.2 declare. It downloads them from
the Atlassian and Maven Central repositories and checks each against the SHA-256 in
`tools/platform-jars.txt`. ScriptRunner is not published, so its endpoint base class is
the one hand-written stand-in; it records the registration and enforces no groups.

For blanked sections and tracked production Groovy files the runner does not load
(such as `tools/typechecked-config.groovy`), the report marks executable
lines as not covered. It finds statement starts and non-constant field initializers
in Groovy's syntax tree without resolving platform classes. This is not a bytecode
line table: a multiline statement can start on a different line from the one JaCoCo
measures. In compiled code, only lines reported by JaCoCo count, so AST-only lines
are not added. For example, JaCoCo reports no lines for `shared/ExportOutcome.groovy`.
The report does not count conditions in code the offline harness cannot compile.
Those sections still need platform tests. No production source is excluded from
Sonar analysis.

The coverage runner compiles with Groovy 3's `--indy`: the default compiler can
emit two copies of the same decision behind metaclass dispatch checks, so JaCoCo
counts both even when the harness uses only one. This changes the coverage
denominators and can change line attribution; it does not change the shipped
scripts, ScriptRunner settings, or the static type check.

To check that a deliberately unexercised branch still appears in the mapped
report, use the same classpath and JaCoCo jars with the optional integration test:

```bash
JACOCO_AGENT_JAR=/path/to/agent.jar JACOCO_CLI_JAR=/path/to/cli.jar \
    python3 -m pytest tests/test_groovy_coverage.py -k unexercised_branch
```

### Groovy static type check

CI compiles the same offline cuts, endpoint plus test harness, and the Groovy tools
under `tools/` with `@TypeChecked` applied to every class and script
(`tools/typechecked-config.groovy`). Nothing is skipped. Stock Groovy 3 silently drops
a type check error whose position key collides with an earlier one (the key is
`(long) line << 16 + column`, a shift taken mod 64), so the configuration uses the
stock checker with the exact line and column as the key. A probe with four errors at
colliding positions runs first; the gate fails unless all four are reported.

The existing code still has static type check errors, mostly dynamic access on
`Object`, maps and test doubles. They are listed in `tools/groovy-stc-baseline.txt`,
frozen at commit 3e7abde. The gate fails on every error that is not in that list. It
compares errors as a multiset keyed by source identity and compiler message, without
line or column, so a fixed error cannot hide a new one. Product-only fragments retain
the original endpoint keys from the baseline; shared units use their canonical paths
and cannot inherit the product-specific allowances.

The live endpoint blocks, the Confluence `Analyzer`, `Db` and `MacroCatalog` classes
and the registry probe need the Jira, Confluence and ScriptRunner APIs, which CI does
not have, so they cannot be type-checked there. On a pull request, CI warns about
every changed Groovy line and every deletion outside the compiled units (blank lines
aside), and about every Groovy file deleted, renamed or copied outside them or changed
as binary, so such a change is never silently green. The local command below exits
with 1 in that case. Additions are checked against the current checkout and removals
against the old scope. For a partially checked file the old source comes from the
blob named on the diff's `index` line; run against the new side in a repository that
has that old blob. An unreadable diff or old source fails the check, in CI too.

With the CI toolchain (Groovy 3.0.21 without the `*jaxb*` jars in `GROOVY_CP`,
JDK 17), run from the repository root:

```bash
bash tools/run-groovy-stc.sh "$(mktemp -d)" stc-current.txt
git diff -U0 --no-color --no-ext-diff origin/main HEAD -- '*.groovy' | python3 tools/groovy-stc-ratchet.py scope
```

The baseline is valid only for the toolchain recorded in it, and it may only shrink;
CI checks that on every pull request. Never add a line to it. When the gate reports a
fixed error, remove it with `python3 tools/groovy-stc-ratchet.py shrink < stc-current.txt`.

## Reporting a wrong number

That is the most valuable issue you can open. Please include the product and ScriptRunner
version, the exact query parameters you used, what the report showed, and what you believe
the correct value is and how you established it. A screenshot of the cell helps.

Do not paste customer data. An anonymised app key and a count are enough.
