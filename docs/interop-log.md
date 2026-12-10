# Interoperability log: our `.cpn` files in other CPN tools

The supervisor meeting on 2026-11-09 asked for models made from scratch with this tool, exported to
`.cpn`, and run in another CPN tool. This file is where those checks are recorded. It is the manual
half of F5's definition of done; the automated half is in the tests, listed at the end.

## The models

All five were made with this tool. The sources are in the app's editable format (or the JSON format)
and the `.cpn` files were written by `cpn convert`:

```bash
cpn convert interop/models/hierarchical.cpnd --to cpn -o interop/cpn/hierarchical.cpn
```

| `.cpn` file | Source | What it exercises | Our result (any seed) |
|---|---|---|---|
| [countdown.cpn](../interop/cpn/countdown.cpn) | [countdown.cpnd](../interop/models/countdown.cpnd) | Integer range colour set, a guard, arcs with bend points | Dead after 5 steps; `Counter` = 1\`0 |
| [producer-consumer.cpn](../interop/cpn/producer-consumer.cpn) | [producer-consumer.cpnd](../interop/models/producer-consumer.cpnd) | Enumeration and `unit` colour sets, a variable bound from its colour set only, a guard with `<>` | Dead with 2\`plum left in `Buffer` |
| [hierarchical.cpn](../interop/cpn/hierarchical.cpn) | [hierarchical.cpnd](../interop/models/hierarchical.cpnd) | A substitution transition, In/Out ports, a fusion set across pages, a function | `Output` = 1\`2++1\`4++1\`6, `Log` = 1\`1++1\`2++1\`3 |
| [records-and-unions.cpn](../interop/cpn/records-and-unions.cpn) | [records-and-unions.cpnd](../interop/models/records-and-unions.cpnd) | Index, record and union colour sets, `ID.all()`, record selectors, union patterns | `Done` = 1\`id(1)++1\`id(2) |
| [simple-protocol.cpn](../interop/cpn/simple-protocol.cpn) | [examples/simple-protocol.json](../examples/simple-protocol.json) | The textbook simple protocol: products, a bidirectional arc, `if` in inscriptions | Dead; `DataReceived` = 1\`"COLOURED PETRI NET" |

## How to check a file in CPN Tools

You need CPN Tools 4.x: Windows, or Wine on macOS and Linux. For each file:

1. Open it with *Load net* in CPN Tools.
2. **Syntax check:** wait for CPN Tools to check the net. Note any red or orange elements and their
   error messages.
3. **Look:** do places, transitions, arcs and inscriptions appear where expected? Note anything
   misplaced.
4. **Simulate:** run to the end (*Play* → *Fast forward* with enough steps). Compare the final
   marking with "Our result" above.
5. **Round trip back:** save the net in CPN Tools as a new file, then run
   `cpn simulate <that file>`. It should still run here.
6. Record the result below with the date, the CPN Tools version and a screenshot (put it in
   `docs/interop/`).

Repeat with CPN IDE (cpnide.org) if it is available. It uses Access/CPN, a different loader, so it
is a second, independent check.

## Results

| Date | Tool and version | File | Opens | Syntax check | Same final marking | Saved file runs here | Notes |
|---|---|---|---|---|---|---|---|
| 2026-12-10 | CPN Tools 4.0.1 | countdown.cpn | ✅ | ✅ no errors | ✅ dead after 5 steps, `Counter` = 1\`0 | ✅ same state space and runs | [screenshot](interop/cpntools-countdown.jpg) |
| 2026-12-10 | CPN Tools 4.0.1 | producer-consumer.cpn | ✅ | ✅ no errors | ✅ dead with 2\`plum in `Buffer` (2 steps in that run) | ✅ same state space and runs | |
| 2026-12-10 | CPN Tools 4.0.1 | hierarchical.cpn | ✅ | ✅ no errors | ✅ dead after 3 steps, `Output` = 1\`2++1\`4++1\`6, `Log` = 1\`1++1\`2++1\`3 | ✅ same state space and runs | Substitution transition, ports and fusion set all accepted |
| 2026-12-10 | CPN Tools 4.0.1 | records-and-unions.cpn | ✅ | ✅ no errors | ✅ dead after 6 steps, `Done` = 1\`id(1)++1\`id(2) | ✅ same state space and runs | |
| 2026-12-10 | CPN Tools 4.0.1 | simple-protocol.cpn | ✅ | ❌ `Color set "BOOL" not defined` | could not run | — | **Our bug**, fixed the same day, see below. [Screenshot](interop/cpntools-simple-protocol-bool-error.jpg) |
| 2026-12-10 | CPN Tools 4.0.1 | simple-protocol.cpn (fixed) | ✅ | ✅ no errors | ✅ dead after 206 steps, `DataReceived` = 1\`"COLOURED PETRI NET", `NextSend` = `NextRec` = 1\`7 | ✅ same state space and runs | Retest after the fix. [Screenshot](interop/cpntools-simple-protocol-fixed.jpg) |

**Setup.** CPN Tools 4.0.1 on Windows 11 on Arm, in a UTM virtual machine on the development Mac
(Apple M3), so CPN Tools ran under Windows' x86 emulation. That is fine for checking that the files
work, but these runs say nothing about CPN Tools' speed (supervisor note 2.6). Each file was opened
by double-clicking it, run with the *Play* tool (50 steps), and closed without saving. Notes for a
rerun:

- Run one CPN Tools at a time. Double-clicking a `.cpn` file starts a new one, and a second one
  could not reach its simulator.
- The simulator (`cpnmld.x86-cygwin`) prints "Cygwin WARNING: Couldn't compute FAST_CWD pointer"
  on this Windows. The simulations ran correctly anyway.
- Windows Firewall asked to let the simulator and Java accept connections from the network. Both
  were cancelled; CPN Tools only talks to its simulator on the same machine, and it worked.

**What simple-protocol.cpn found.** Its declarations have `var success : BOOL;` and no
`colset BOOL = bool;`. This tool knows `UNIT`, `BOOL`, `INT`, `INTINF`, `TIME`, `REAL` and `STRING`
without a declaration. In CPN Tools they are only the standard declarations a new net starts with,
so a file must declare them. CPN Tools rejected the variable, and then the two arcs that use
`success`. The other four models declare all their colour sets, which is why they passed. Our own
tests could not catch this: they read our files back into this tool, which knows `BOOL` anyway. The
exporter now puts `colset BOOL = bool;` (and the like) first for each standard colour set a model
uses but does not declare (`CpnToolsWriterTest.standardColourSetsThatAreUsedButNotDeclaredAreDeclared`),
and [simple-protocol.cpn](../interop/cpn/simple-protocol.cpn) was regenerated. The other four files
came out byte for byte the same.

The fixed file was opened in CPN Tools the same day: it passes the syntax check and ends with the
same marking as here. So F5 now holds for all five models in CPN Tools itself.

**The round trip back (step 5).** Each of the five files was then opened in CPN Tools and saved with
*Save net*, which rewrites the whole file in CPN Tools' own way (the files grew by about half, e.g.
countdown.cpn from 12 to 18 KB). Read back into this tool, every saved file has the same state space
as the file we wrote (nodes, arcs and dead markings), and gives the same final marking with the same
seed. The saved files are kept in [interop/cpn-tools-saved](../interop/cpn-tools-saved), and
`InteropModelsTest.filesSavedByCpnToolsRunLikeTheirSource` checks on every build that each still
runs step for step like its source. To get the files out of the virtual machine, they were sent to
the Mac over UTM's private network (a small upload page and server, used only for this).

## What a failure would most likely be

These are the parts of a generated file most likely to trip CPN Tools, so check them first if a
file does not open:

- **GUI state.** We write CPN Tools 4.0.1's default options, one binder showing the top page, and
  no `IndexNode` (the index tree's open/closed state). If CPN Tools rejects the file, the
  `IndexNode` is the first suspect.
- **Declarations.** Each declaration is written twice, as XML structure (`<int><with>…`) and as
  layout text, as CPN Tools does. A colour set kind written slightly differently from CPN Tools
  would show up in the syntax check. (The one failure so far was here, though not of this kind: a
  standard colour set used without being declared, see above.)
- **Label positions.** Inscriptions are placed at fixed offsets from their place or transition,
  and labels may overlap. This is cosmetic.

## Automated checks (run in CI)

- `InteropModelsTest`: each committed `.cpn` file is exactly what `cpn convert` writes for its
  source, and it runs with the same trace as its source for seeds 1, 2 and 3. The same holds for
  each file CPN Tools saved (`interop/cpn-tools-saved`).
- `CpnToolsWriterTest.aModelMadeFromScratchBecomesACompleteCpnToolsFile` checks a model made from
  scratch:
  - it has every top-level element CPN Tools writes;
  - all ids are unique;
  - every reference (arc ends, fusion members, port/socket pairs, instances, binder sheets) points
    at an element.
