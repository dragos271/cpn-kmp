# The supervisor's `Pathology.cpn` in cpn-kmp

The supervisor cancelled the meeting of 2026-11-30 and suggested we look at `samples/Pathology.cpn`
in the public repository [webminz/cpnui](https://github.com/webminz/cpnui), a browser-based CPN
editor (Angular, built mostly with Claude Code according to its README). This file records what we
found on 2026-11-30. The model itself is not copied into this repository.

## The model

Written by CPN Tools 4.0.1. It is timed and hierarchical: 4 pages (`main`, and substitution pages
`Arrivals`, `grossing`, `dispatch`), 36 places, 22 transitions, 86 arcs.

- **Colour sets:** cases `CID * PRIO * Specimen`, blocks, slides, technicians and pathologists with a
  proficiency factor, and batches as lists (`BlockBatch = list Block`, `SlideBatch = list Slide`).
- **Time:** a working day and a night (`()@+480`, `()@+960`). Processing runs overnight (`@+840`).
- **Random delays:** `poisson`, `uniform`, `normal` and `erlang`, through CPN ML functions such as
  `grossingDuration` and `microDuration`. The comments say the numbers are for the demo and would be
  learned from data later, which is our Python `delay_section` idea (F13).
- **Batches:** `loadProcessor` adds blocks to a batch with `bl ++ [b]` while `length bl < 150`.
  `staining` takes slide batches with 6 to 15 slides.
- **Declared but not used:** the standard priorities `P_HIGH`, `P_NORMAL` and `P_LOW` (no transition
  has a priority) and the monitor block (empty).

## What our tool needed (fixed 2026-11-30)

1. **`erlang`** was missing: CPN Tools' `erlang : int * real -> real`, the sum of `n` exponential
   draws with rate `r` (mean `n / r`). It is now in the library and the type checker, with a test of
   its mean and variance.
2. **`++` on a place of lists:** `bl ++ [b]` on a `BlockBatch` place must give one longer list,
   because a multiset is a list in CPN Tools. We gave two tokens, `bl` and `[b]`. Two places in the
   code did this: when loading, a sum on an arc was split into one arc per summand, and `++` on two
   lists returned a multiset. Now a sum on a list place stays one arc, and `++` on two lists is the
   joined list. There is a regression test with a three-line batch model.

After these two fixes the model loads and runs in `cpn simulate` (not yet tried in the app). All tests pass on
every runtime.

## What we noticed in the model

These are the same in CPN Tools; they are about the model, not about either tool. The sample may
simply be unfinished. They are questions for the supervisor, not changes we made to his file.

1. **Grossing:** `work` and `fwd` both take the order `(c,i,sl)` from the same place. A case either
   gets its blocks cut (`work`) or goes to `IN_LAB` (`fwd`), never both. So the slides that reach
   `dispatch` never find their order, and no case reaches microscopy.
2. **Processing** takes the block batch and does not put an empty batch `[]` back. After the first
   night, `loadProcessor` can never fire again and blocks pile up.
3. **Staining** takes a slide batch and does not put `[]` back. With 3 batches in the initial
   marking, only 3 staining runs ever happen.

In a seeded run of the file as it is, after 3,000 steps (about 6 model days): 1,761 blocks wait for
the processor, 328 orders wait in `IN_LAB`, and 0 cases are answered.

**With our guess at the missing arcs** (in a local copy only: `work` puts the order on a new place
that `fwd` reads, and `processing` and `staining` each put back `[]`), cases flow end to end: after
10,000 steps (about 8 model days), 81 cases are answered. With the demo numbers, the lab is then
overloaded at the processor: one batch of at most 150 blocks per night, against several hundred blocks
cut per day. So blocks keep piling up, which is the kind of finding a planning report should show.

## Performance on this model

A step slowed down as the queues grew. The cause was the binding search on places with thousands of
timed tokens: `loadProcessor` tried every waiting block before its guard `length bl < 150`, which
depends only on `bl`, rejected the full batch, and the search rebuilt the list of a place's tokens
every time it looked at it. Fixed on 2026-11-30 (details in
[performance.md](performance.md#a-model-whose-queue-grows)): each part of a guard is now checked
as soon as its variables are bound, and the tokens are walked where they are. The runs give exactly
the same results as before, with the same seed.

| Run (JVM, seed 1, same machine) | Before | After |
|---|---|---|
| The file as it is, 3,000 steps | 11.7 s | 3.0 s |
| With our guessed arcs, 10,000 steps | 30.5 s | 2.4 s |
| With our guessed arcs, 20,000 steps | | 7.5 s |

Time still grows faster than the number of steps, because the queue in front of the processor
grows without limit in this model. Two things are left. Choosing a step lists every binding of the
chosen transition, one per waiting block. And `dispatch` pairs every waiting order with every slide
through the guard `#1 sd = #1 c`, which needs an index on `#1` to avoid. Both are possible next
steps; we have not timed CPN Tools on this model.

## The other samples in that folder (2026-11-30)

To look for more gaps of this kind, we ran the other seven `.cpn` samples there (the two `.pnml`
files are not read by this tool). None of them is copied into this repository.

| Sample | First run | Cause | Now |
|---|---|---|---|
| `ResourceAllocation.cpn` (CPN Tools 1) | ✅ runs | | Runs. Its state space passes 1,000,000 nodes: it has a cycle counter, so it is infinite |
| `TimedProtocol.cpn` (CPN Tools 1) | ✅ runs | | Dead after 79 steps. Timed, so the state space is infinite |
| `ensembleController.cpn` | ✅ runs | | Runs. Full state space: 25,664 nodes, no dead markings |
| `signing_docs.cpn` | ✅ runs | | All three documents collect their signatures in lists and are released. Full state space: 287,496 nodes |
| `termostat.cpn` | ❌ type error | **Ours:** `1`()@0`, a token with an absolute timestamp, was read only as list append | Runs. `@` is now also a timestamp when the right side is an int |
| `PetriNet.cpn` | ❌ crash | **The file:** an arc's place and transition ends are swapped. **Ours:** we crashed instead of saying so | Clear error: "arc b->c ... has place end b, which is not a place (the arc's ends are swapped)" |
| `patient_punch_card.cpn` (written by CPN Editor) | ❌ error | **The file:** `fun d = ...` has no argument, which is not valid SML | Unchanged; CPN Tools rejects it too |

`termostat.cpn` also has `b@+60` on an input arc of `cool_down` and returns the token with no delay,
so `cool_down` fires over and over at time 0 and the temperature falls without limit. That is the
model. But a delay on an input arc is something we ignore, while CPN Tools gives it a meaning (it
lets a token be taken early; cpntools.org does not document the exact rule). We now say so in a note
when such a file is opened, so the difference cannot pass silently.

### The library against CPN Tools' documentation

We compared our library with the functions cpntools.org documents: random distributions, colour set
functions, multiset and timed multiset operators.

- **Added:** the seven missing distributions, `binomial`, `chisq`, `student`, `gamma`, `beta`,
  `rayleigh` and `weibull`, each with its documented argument checks and a test of its mean and
  variance. Now all 14 are there. Also added: `+++` (timed sum), `ext_ms`, and `x@t` timestamps.
  For `weibull` the page gives no formula; we take `lambda` as the scale and `k` as the shape.
- **Still missing:** `cs.lt`, `cs.of_<id>` and `cs.set_<id>` (union and product helpers named after
  each component), `@@+`, the `cs'timed` functions, and stream input and output. A model that uses
  them stops with "unbound value", so the gap is loud, not silent.
- **Multisets are lists:** the `++` bug came from code that treated a multiset as a bag where CPN
  Tools treats it as a list. We checked the other operations for the same mistake: `--`, `filter`,
  `ext_col` and `ext_ms` on a list now give a list too, so `bl -- [b]` on a place of lists is one
  token, as in CPN Tools. On a place of single values the result is still its elements. A test model
  covers both. The other multiset operations (`==`, `size`, `cf`, `<<=`, ...) return a number or a
  boolean, so they cannot give the wrong tokens.

What this does not cover: we have not compared any of these runs with CPN Tools itself, which is the
only way to catch differences in behaviour we have not thought of (open item 4 in the supervisor notes).

## Questions for the next meeting

- Are the three spots above intended, or is the sample unfinished? Is our guess at the arcs right?
- Should we use this model as the pathology lab use case instead of, or next to, ours
  ([examples/pathology-lab](../examples/pathology-lab/README.md))?
- Priorities are declared in it. Does he want priorities supported (one of our open questions)?
