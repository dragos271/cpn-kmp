# Feature specification

This file is the contract for each feature. For every feature it gives:

- **scope**: what is in and what is out;
- **definition of done (DoD)**: checks anyone can run to decide whether the feature is finished;
- **status**: where the feature stands.

The reasons behind the features are in [vision.md](vision.md), and the order of work is in
[TASKS.md](../TASKS.md). Work produced by the AI is accepted against these DoDs, as described in
[ai-process.md](ai-process.md).

Status values: **done**, **partial**, **not started**. Every point from the supervisor meetings is
tracked in [supervisor-notes.md](supervisor-notes.md).

## Definition of done for every feature

A feature is only done when all of these hold, in addition to its own DoD:

1. Its tests are in `commonTest`, and CI is green on Linux, macOS and Windows for JVM, JS, Wasm and
   native.
2. `./gradlew ktlintCheck` passes.
3. There is at least one test that would fail if the feature were removed or broken. This is
   checked by breaking the code on purpose (see [ai-process.md](ai-process.md#3-check-that-the-tests-can-fail)).
4. The user-facing docs are updated: README, `docs/`, and the status in TASKS.md.
5. It can be shown in two minutes, from the `cpn` command or in the app.
6. Every simplification is written down here or in TASKS.md, not hidden.

---

## F1 Untimed simulation

**Scope.** In: multisets, places, transitions, arcs, guards, the enabling and firing rule, binding
search, hierarchy (substitution transitions, port/socket, fusion sets), and a seeded random
simulator with stop conditions. Out: priorities on transitions and inhibitor/reset arcs (they are
not part of the textbook CPN definition; see the open questions).

**DoD.**
- The textbook chapter 2 examples give the expected enabled bindings.
- A hierarchical net behaves like its hand-flattened version.
- The same seed gives the same trace on JVM, JS and native.

**Status: done** (T1.2–T1.7).

## F2 CPN ML inscriptions

**Scope.** In: declarations (`colset`, `var`, `val`, `fun`, `datatype`, `exception`, `local`,
`globref`, `open`), every colour set kind, a Hindley–Milner type checker, an evaluator, and the
Basis functions that models use. Out: SML modules (`structure` and `signature`), and `IntInf`
bignums (decision D8).

**DoD.**
- The I1 nets rebuilt with CPN ML text give identical traces.
- Every name the type checker knows has a value at runtime.
- Every corpus declaration block parses and type-checks (waits for F4).

**Status: done**, except checking the corpus.

## F3 Editable model and app

**Scope.** In: a model document with ids, layout and inscription text; a desktop and web app that
can draw, edit, undo and redo, show live errors, simulate, and open and save files. Out:
collaborative editing, and styling arcs and nodes (colours, line widths).

**DoD.**
- An edited model runs in the app, and gives the same trace as `cpn simulate` for the same seed.
- Errors point at the element and the text that is wrong.

**Status: done** (A1–A6).

## F4 `.cpn` import

**Scope.** In:
- the CPN Tools 4.x XML: pages, places, transitions and arcs with positions;
- every inscription, including names, colour sets, initial markings, guards, arc expressions and
  `@+` delays;
- declarations (`globbox`, including nested blocks);
- hierarchy (`subst`, port/socket, fusion);
- arcs that go both ways (`BOTHDIR`).

Out: monitors, simulation options and graphics-only elements (auxiliary shapes and text, kept
unchanged only where F6 needs them).

**DoD.**
- At least 30 corpus models (F12) import without crashing.
- Every element that is not supported is reported by name: nothing is silently dropped.
- Each imported model type-checks, or its failures are categorised.

**Status: done** (T3.1, 2026-11-10).
- All 49 corpus models import; 35 type-check and run (26 before T2.10 made multisets lists).
- The remaining 14 are categorised in [corpus-results.md](corpus-results.md): 7 because they use SML file
  I/O or load `.sml` files, 3 because they need absolute timestamps (`@`), 2 because they use inhibitor
  arcs, and 2 for smaller gaps.
- Ignored features are listed in the import notes, and unsupported ones are reported as problems.

## F5 `.cpn` export

**Scope.** In: write any document our tool can hold as CPN Tools 4.x XML, so it opens in CPN Tools,
including models made from scratch in the app. Out: CPN Tools state that only the GUI uses, such as
open binders and window positions; we write fixed defaults for these.

**DoD.**
- The exported files are valid XML in the CPN Tools 4.x DTD structure (tested automatically).
- At least five models made from scratch in our app were opened and simulated in CPN Tools, and
  optionally in CPN IDE. Each check is recorded in `docs/interop-log.md` with the tool version, the
  date, what was checked and a screenshot.

**Status: done, except the manual check.**
- Export works from `cpn convert` and from the app.
- The structure checks and the five models made from scratch are tested automatically.
- Opening the five files in CPN Tools ([interop-log.md](interop-log.md)) is still to do, because it needs Windows.

## F6 Round-trip stability under repeated import/export (important)

This was raised as important in the supervisor meeting on 2026-11-09.

**Scope.** Every path through our formats:

- `.cpn` → our tool → `.cpn`
- `.cpn` → our document JSON → `.cpn`
- the app's save → open → save

**DoD.** This is a property, checked by automated tests on the whole corpus and on randomly
generated nets:

1. **Nothing is lost.** For model *M*, `import(export(import(M)))` equals `import(M)`. "Equal"
   means the same pages, places, transitions and arcs with the same ids, names, inscription text,
   declarations, hierarchy and positions (within 0.01). The two must also behave the same: the same
   initial enabled bindings, and the same trace for seeds 1, 2 and 3.
2. **Exporting is a fixed point.** From the second export on, the bytes are identical:
   `export(import(export(import(M))))` gives exactly the same file as `export(import(M))`. Running
   this for 5 cycles is a CI test.
3. **Normalisations are listed.** Any change we make on the first import is listed in
   `docs/cpn-format.md`, for example reformatting whitespace or adding missing ids. Nothing else
   may change.
4. **Random nets.** A property test generates random nets (random pages, places, arcs, colour sets
   and markings) and checks 1 and 2 for at least 500 cases per CI run.
5. **The same in the app.** Opening and saving a model 5 times in the app gives identical files.

**Status: done** (T3.1b, T3.1c).
- All 49 corpus models come back byte for byte when unchanged, and generated files import as the
  same model.
- Exporting is a fixed point over 5 cycles.
- 500 random nets per CI run pass the same checks, and the app's own format passes save → open → save.
- The normalisations of a *new* file are listed in [cpn-format.md](cpn-format.md#writing).

## F7 Timed nets

**Scope.** In:
- timed colour sets (`colset T = ... timed`);
- tokens with an **integer** timestamp, so a token is *available* only when its time ≤ the global
  clock;
- delays on transitions (`@+` in the time region) and on output arcs (`expr @+ d`);
- `time()`;
- a global integer clock with the CPN Tools earliest-time step rule: when nothing is enabled now,
  move the clock to the earliest time at which something becomes enabled.

Out: real-valued time, and `@@` absolute timestamps (unless the corpus needs them).

**DoD.**
- The timed protocol example from Jensen & Kristensen gives the same sequence of (time, transition)
  as CPN Tools for a fixed choice sequence.
- Tokens are not available before their time (unit tests).
- The clock never goes backwards (a property test).
- The app shows timestamps (`1`x@5`) and the clock.

**Status: done, except the comparison with CPN Tools** (T3.2, 2026-11-10).
- The textbook timed protocol runs with model time. Its first steps (Send Packet at 0, Transmit Packet at 9,
  retransmission due at 109) were checked by hand against the semantics.
- Availability, delays, the clock moving forward, and "the clock never goes backwards" are tested, and the app
  shows timestamps and the clock.
- Matching CPN Tools' trace needs CPN Tools (T4.1).

## F8 State space and standard report

**Scope.** In:
- a reachability graph built breadth-first, with limits on nodes and on time;
- SCCs;
- the CPN Tools standard report: statistics, home markings, dead markings, dead and live
  transitions, integer and multiset bounds, and fairness;
- `cpn statespace`, with text and JSON output;
- the report view in the app (A7).

Out: symmetry and equivalence reductions, the sweep-line method, and CTL/ASK-CTL model checking
(possible future work).

**DoD.**
- The node and arc counts and the report values equal CPN Tools on at least 10 corpus models
  (golden files, T4.1).
- The report format follows the CPN Tools section order.

**Status: done in the CLI, the library and the app** (Analyse mode, 2026-11-25); the comparison with CPN Tools (T4.2) remains.
- The reachability graph (T3.3) and the standard report with SCCs (T3.4) are done: `cpn statespace --report`.
- Sizes and report values are checked independently on textbook models: the limit protocol has 13,215 nodes,
  52,784 arcs and 5,013 SCCs.
- Example reports are in [reports/](reports/).
- Node and arc counts equal CPN Tools on 11 models, using the CPN Tools reports in Garvik's
  thesis ([reference/garvik-2022](../reference/garvik-2022/README.md), `CpnToolsReferenceTest`).
  That covers the counts part of the DoD for those models; the other report values still need
  CPN Tools output (T4.1).

## F9 Python-like inscription syntax

**Scope.** As in the T2.6 spec: a second front-end that produces the same AST as CPN ML, so types
and evaluation are shared.

**DoD.**
- There is a written spec with a mapping table from SML to the new syntax.
- The same model written in both syntaxes gives an identical AST.
- There is a translator from SML to the new syntax.

**Status: on hold.** At the latest supervisor meeting the direction changed: inscriptions stay
Standard ML, as in CPN Tools, and Python comes in as the language for *external functions* (F13).
To confirm with the supervisor before F9 is dropped.

## F10 Diagnostics

**Scope.** One `Diagnostic` type, used by the command line, the app and the API.

**DoD.**
- Golden tests cover the error messages.
- Command-line output is in a rustc-like format.

**Status: partial.** Located errors exist, but there is no unified type yet (T2.9).

## F11 Public API and full CLI

**Scope.** `CpnModel.load()`, `.simulator(seed)` and `.stateSpace()`, plus the commands
`cpn check|simulate|statespace|convert`.

**DoD.** API docs are generated with Dokka, and the exit codes are documented.

**Status: partial.** `cpn simulate` exists (T3.6, T3.7).

## F12 Model corpus and reference outputs

**Scope.**
- At least 30 `.cpn` models collected from the web, with their source and licence;
- golden outputs from CPN Tools for them: enabled bindings, markings after N fixed steps, and state
  space size.

**DoD.**
- `corpus/manifest.json` lists every model.
- The golden files are generated by a script that is in the repository.

**Status: partial.** The corpus is done (T3.5): 49 models, listed in `corpus/manifest.json` with their source
and the features they use. The golden outputs from CPN Tools wait for T4.1.

## F13 External functions in Python

**Why.** In a real model some values come from data, not from the modeller. In the pathology lab
(F15), how long sectioning takes depends on the specimen, the worker and the day; a lab worker who
has fitted those times in Python should be able to hand over a function, `delay_section`, that the
model calls, instead of the modeller typing a delay into every transition.

**Scope.** In:
- an annotation in an SML comment that binds a CPN ML function to a Python function (decided
  2026-11-25: a new `extern` keyword would make the file unreadable for CPN Tools):
  ```sml
  (* @python patholab.py delay_section *)
  fun delaySection (w : INT, skill : INT) : INT = 300 div skill;
  ```
  The body is an ordinary SML fallback, so the file still opens and runs in CPN Tools; our tool
  calls the Python function instead;
- values passed as JSON: `int`, `real`, `string`, `bool`, enumerations (as strings), products and
  lists (as arrays), records (as objects), unions (as `{"tag": ..., "value": ...}`);
- checks: the result is type-checked against the declared type, and an error says which function
  returned what, at which step;
- reproducibility: the Python side gets a seed derived from the simulation seed, so a seeded run
  gives the same trace again (with the same Python packages);
- runtime: on the JVM (command line and desktop app), one Python process, started when first
  needed and talked to over standard input/output; elsewhere the fallback bodies run, with a note.
  Native and the browser (Pyodide) are possible later.

Out: Python in inscriptions themselves (that was F9); calling the engine *from* Python (a possible
later Python package).

**DoD.**
- A model with an external delay function runs from `cpn simulate` and in the desktop app.
- The same model, with the fallback body, opens and runs in CPN Tools unchanged.
- A wrong return type, an exception in Python, and a missing module each give a located error.
- Overhead per call is measured and reported in [performance.md](performance.md).

**Status: done** (2026-11-25), on the JVM. Guide: [python-functions.md](python-functions.md).
- `cpn simulate`, `cpn perf` and the desktop app run models with Python functions; a changed `.py`
  file is picked up at the next simulation.
- A wrong result type, an exception in Python, a missing file and a missing function each give an
  error naming the function and its declaration (`ExternalFunctionTest`, `PythonFunctionsTest`).
- Seeded: the same seed gives the same run, other seeds other runs.
- Overhead: about 50–70 µs per call ([python-functions.md](python-functions.md#practicalities)).
- Hardened 2026-11-28: simulations calling Python at the same time are locked and keep their own
  random state; a call that does not answer within 60 s (`CPN_PYTHON_TIMEOUT`) stops Python and is
  reported; NumPy arrays and values are returned correctly and NumPy follows the seed; an M/M/1 queue
  with Python service times agrees with queueing theory (`PythonQueueTest`), in CI with NumPy.
- Not yet checked by hand: opening an annotated model in CPN Tools (needs Windows or Wine); the
  annotation is an ordinary comment there.

## F14 Performance report from simulation

**Why.** The end goal of the pathology case is a report that supports planning: for example, how
turnaround time changes with one more lab worker. CPN Tools does this with monitors and its
performance report; Garvik's tool and ours do not yet.

**Scope.** In:
- data collectors on places and transitions (CPN Tools "monitors"): counts, token waiting times,
  queue lengths, resource utilisation;
- batch runs: N independent replications with different seeds, each until a stop time or step
  count;
- `cpn perf model.cpn --replications 30 --until-time 10000`, writing a report (text, Markdown
  and JSON) with mean, standard deviation and 95 % confidence interval per measure;
- the same studies in the app (Analyse mode);
- parameter sweeps with `--set` (e.g. `--set WORKERS=3,4,5`), so scenarios can be compared side by
  side.

Out: CPN Tools' own monitor code (SML functions written into `.cpn` files) at first; importing those
is a later step.

**DoD.**
- On a textbook queueing model (M/M/1 as a CPN), the reported mean waiting time is within the
  confidence interval of the analytical value.
- Replications are reproducible from the seed on every platform.
- The pathology model (F15) produces a report with turnaround time per specimen type.

**Status: partial** (2026-11-25). Done: monitors (marking size, occurrences, observations with a
CPN ML expression), replications with Student's t confidence intervals, warm-up, scenario sweeps
with `--set`, text/Markdown/JSON output: `cpn perf` ([performance-reports.md](performance-reports.md)).
Checked: the M/M/1 queue's utilisation, L, W and throughput lie in their 95 % intervals, and a
deterministic queue gives exact values (`PerformanceTest`); replications repeat exactly from their
seed on JVM, JS and Wasm. `"when"` limits an observation to some occurrences, and `"available"`
counts only tokens whose time stamp has passed (idle workers). The pathology lab example (F15)
compares two arrival rates.
The app's Analyse mode runs the same studies (2026-11-25), with the same code as `cpn perf`;
its monitors are edited in a table (or as JSON), 2026-11-28.
Remaining: importing CPN Tools' own monitors.

## F15 Use case: pathology lab

**Why.** To show the tool's general features on a real kind of process, not only on textbook
models. At the meeting of 2026-11-23 the supervisor sketched, on the whiteboard, how a CPN could
describe his pathology lab. The sketch is an illustration of how the tool could be used there, not
a request to build something for the lab: the deliverables are the general features (F13, F14),
which he can use with his own models and data.

**Scope.** The sketch, made runnable: Arrival → Registration → Grossing → Processing (`@+24hrs`) →
Embedding → Sectioning → Staining → Scanned → Microscopy → Answered, with an "order more" loop, a
worker pool `(id, skill)`, and `@+ delay_section` computed by Python (F13); and a performance
report with a what-if scenario (F14). Out: anything specific to one lab, its data, or lab-specific
engine features.

**DoD.**
- The example runs in our tool, with its CPN ML fallback, and as a `.cpn` file for CPN Tools.
- It shows F13 (Python delay) and F14 (report with a what-if scenario).

**Status: done** (2026-11-25): [examples/pathology-lab](../examples/pathology-lab/README.md).
`PathologyLabExampleTest` runs it with Python, with the fallback, and from the `.cpn` file (same
results). A what-if: one case every 30 minutes overloads the two workers (queues grow, turnaround
about 36 hours); every 40 minutes the lab keeps up (about 27 hours). Two weeks, 10 times over, take
about 4 seconds. (A first, larger lab model with nine stations was replaced by this sketch on
2026-11-25; its only lasting effect was the speed-ups it showed were needed.)

---

## Out of scope

| Feature | Why |
|---|---|
| Access/CPN extension protocol | We are the engine; we don't plug into CPN Tools |
| Full SML (modules and functors) | Not used in the model corpus (D4) |
| Real-valued time | The supervisor asked for integer time; CPN Tools models rarely need more |
| Multi-user editing, a cloud service | Not part of the thesis |
| Copying the CPN Tools GUI | The app follows draw.io conventions instead (decided 2026-10-27) |

## Open questions for the supervisor

- **Inhibitor and reset arcs:** CPN Tools has them, but they are outside the textbook CPN
  definition. Only 2 of the 49 corpus models use them. Should we support them?
- **Transition priorities:** these come up in Gjesdal's 2PC model (`P_HIGH`) and in 8 of the 49
  corpus models, including MQTT and Paxos. Should we support them?
- **Monitors:** 6 corpus models have monitors. The plan is to import them and keep them, without
  running them.
- **F9:** is the Python-like syntax for inscriptions dropped, now that Python comes in as external
  functions (F13, built with an annotation in an SML comment)?
- **Earlier tools:** Garvik's F# simulator, the one the supervisor is interested in, was received
  and run on 2026-11-23 ([performance.md](performance.md)). Gjesdal's editor
  (`smartoceanplatform/cpn-editor`, private) is low priority; its column in
  [comparison.md](comparison.md) comes from the thesis alone.
