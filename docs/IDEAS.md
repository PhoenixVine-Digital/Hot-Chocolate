# Ideas backlog

Syntax sugar and features that came up, got weighed, and are worth doing —
just not right now. Not a roadmap with dates, a parking lot: each entry
should have enough context that picking it up later doesn't need
re-deriving the reasoning from scratch. Move an entry into ARCHITECTURE.md
(with a real implementation, not just a description) when it actually
gets built; delete an entry if it turns out to be a bad idea on reflection
rather than leaving it here stale.

Documentation-tooling ideas (everything building on top of the `hc doc`
Markdown renderer — both the structured `///` doc-comment feature
itself and the renderer shipped in `selfhost/` 2026-09-03, see ARCHITECTURE.md's
own "Structured `///` doc comments" section) live in their own file,
`DOC_TOOLING_IDEAS.md`, rather than mixed in here — it's a coherent
enough theme to read as a group. Minecraft/Forge-library ideas (a
separated `hotc-mc` binding
library) live in `HOTC_MC_IDEAS.md` — that file also flags a couple of
compiler-feature requests (generalizing `@serializable` to a second
target, an `@packet` registration directive) that surfaced while
sorting library ideas from language ones; worth folding proper entries
for those into this file if they get picked up. A general-purpose
concurrency library (`PhoenixPool`/task graphs, built entirely on the
existing `extern class` FFI, no new compiler feature) lives in
`PHOENIX_FLIGHT_IDEAS.md`, cross-referenced from this file's own "ECS
with ownership-derived system scheduling" entry — that's the one place
a real language feature (compiler-verified parallel-safety) is still
genuinely needed. Windowing/rendering (`stdlib/window.hotc`, the
eventual `graphics.hotc`, and the explicitly-decided OpenGL-now/
Vulkan-before-ship backend plan) lives in `GRAPHICS_IDEAS.md`, same
spun-out-once-it-became-real pattern as the other two.

## Good ideas, real design cost — defer

### Import/visibility: per-module names (types, functions, statics) and `import ... as` shipped (see ARCHITECTURE.md); a real "library" still open

Shipped: `priv` types (2026-09-23), and (2026-12-04) same-named structs/enums/interfaces, functions and statics in different modules with `import a.b.Name as Alias;` to say which one a file means.

Still open:

* **A library as its own compile.** A "library" is still just another directory in the same compile. A real one (its own dependencies, versioned, compiled separately, only its `pub` surface visible to a
  consumer) is the same design problem as `HOTC_MC_IDEAS.md`'s "no cross-compile dependency mechanism exists yet", and is likely one design effort with the build tool entry below.
* **Qualified paths and wildcard imports** -- built after all (2026-12-04) in the token-level pass, once functions and statics shared it: `a.b.Name` inline and `import a.b.*;` (see ARCHITECTURE.md).

### ECS with ownership-derived system scheduling -- built; `@main_thread` is inferred, entities can be despawned and queried (see `ECS_IDEAS.md`)

**Status, 2026-09-09**: spun out into its own file, `ECS_IDEAS.md`, the same
way Phoenix Flight got `PHOENIX_FLIGHT_IDEAS.md` once it became a real,
actively-worked feature — that's now where the live design, phase plan
(verification-only first, real parallel dispatch later), and open questions
live. This entry stays as the original motivating sketch/pitch; don't track
the design twice once `ECS_IDEAS.md` exists.

```
component Transform { x: Float, y: Float }
component Velocity { dx: Float, dy: Float }

system Movement {
    fn run(transforms: &mut Transform, velocities: &Velocity) {
        transforms.x += velocities.dx;
        transforms.y += velocities.dy;
    }
}
```

The single most *HC-specific* idea in this whole backlog, and worth
calling out as the flagship entry here rather than burying it among the
others: this is the actual reason Rust game engines built around an ECS
(Bevy chief among them) lean on the borrow checker at all — a system
declaring `&mut Velocity` vs `&Velocity` isn't just safety, it's the
*scheduling signal*. Two systems that only ever read the same component
can run in parallel; a system that writes a component can't run
alongside anything else touching it. The scheduler doesn't need a
separate dependency-declaration mechanism (`reads X, writes Y` written
out by hand) — it can derive the whole thing from the exact `&`/`&mut`
annotations this checker already parses, tracks, and enforces for
completely different reasons (move/alias safety) today. No other JVM
language could do this the same way, because no other JVM language
tracks `&` vs `&mut` on component access to begin with — this is a
legitimate "why HC, not Kotlin" pitch, not a stretch feature bolted on
for novelty.

**Real design work, and it's substantial**: this isn't "add a `system`
keyword," it's a whole runtime (component storage — likely archetype-
or sparse-set-based given the perf expectations of anything calling
itself an ECS; a scheduler that topologically sorts systems by derived
read/write conflicts and actually parallelizes non-conflicting ones,
meaning real multi-threaded codegen, an area this compiler has never
touched; query iteration codegen that's actually competitive with a
hand-written loop, not just "correct"). Precedent worth studying before
designing this: Bevy's own scheduler and its `SystemParam`/
`WorldQuery` trait machinery, and where its ergonomics do vs don't
translate to a language with real static generics instead of Rust's
trait-solver-driven query DSL. Revisit once the language has a real
concurrency story at all (see "Native concurrency primitives" below,
and `PHOENIX_FLIGHT_IDEAS.md` for the library layer that story would
actually run on) — scheduling *parallel* systems safely presupposes a
real threading model to schedule them onto. `PHOENIX_FLIGHT_IDEAS.md`'s
task-pool/dependency-graph half is buildable independently and first
(plain library code, no compiler changes); the compiler-verified
"these systems can't alias the same `&mut` component" half described
here is the one genuinely new piece of design — don't track it twice
under two different names once both files exist.

**Bonus, cheap on top of this if it ships**: a small `@profile` marker
(same shape as `@must_use`/`@dev` above, no new mechanism) recorded per
`fn` — but on a `system`, it's more useful than on an arbitrary
function, since the scheduler already knows *which components a system
touches and whether it ran in parallel*. A profiler event built from
that is structured data ("Movement system, wrote Transform, ran
alongside Audio"), not just a raw JVM stack trace. Not worth its own
entry — genuinely small once systems/scheduling exist, not worth
building standalone before they do.

### `@deterministic` + built-in state replay/rewind -- shipped, including delta storage (see ARCHITECTURE.md)

Shipped: `@deterministic` rejects calls to `random_new`/`nanoTime`/`currentTimeMillis`, directly or through plain helpers, methods and associated fns (2026-12-04); `@derive(Snapshot)` gives per-struct
`snapshot()`/`restore()` (a shallow copy); `stdlib/replay.hotc` (`use replay;`, 2026-12-04) adds `Timeline<T>` (a snapshot per tick, `scrub` to look at any tick, `rewind` to continue from a past one, a `capacity`
that drops the oldest) and `InputLog` (what the player did, by tick), so "restore tick N and run the logged inputs again" reproduces a run (`examples/replay_timeline.hotc`).

Still open, and not planned until a game needs it:

* **Effect tracking beyond the blocklist.** `HashMap` iteration order, thread scheduling and any `extern class` call are not analysed (`extern` is "trust the declaration"
  by design). A real guarantee would need an effect type system plus an explicit `@non_deterministic` opt-out.

Done since: `TextTimeline` (2026-12-05) stores only the fields that changed, on a `@replicated` struct's text form, with a whole copy every `key_every` ticks (`examples/replay_delta.hotc`). What it does not do: changes inside one field, collection fields, or recording mutations (event sourcing) rather than states; those wait for a game that needs rollback netcode.

### Events/signals -- shipped: compile-time-wired handlers, `cancellable`, handler `priority`, named handlers switched on/off, and run-time `dynamic` listeners (see ARCHITECTURE.md)

Nothing left open. Not done, by choice: listeners that outlive a hot reload (a closure belongs to the version that made it), and per-listener priority (a dynamic listener runs after the `handle` blocks, in the order added).

### Networking: `@rpc`, `@replicated` and `@server`/`@client` build sides shipped (see ARCHITECTURE.md); only small leftovers open

Shipped (2026-12-04): server-authoritative design, `@rpc` fns (a call is a request that runs where it is received), `@replicated` structs with a text form, `Replica` change detection, all in `stdlib/rpc.hotc`
over any transport; `rpc_to(client)` for server-to-client calls; `@server`/`@client` also on methods, fields (in the struct and in a literal), statements and `if`/`while`/`for`; `side = "server"` in the Gradle plugin; the IntelliJ parser knows them; results (`@rpc fn f() -> Int` gives a request number, answers by `rpc_ready`/`rpc_result_*`); and `@server` / `@client` items left out of the other side's build with `--side`.

Still open:

* **Finer replication.** Per-field deltas are in (`Replica::delta`); replicating collections of entities (join in progress, interest management, interpolation) belongs on top of `Replica`, not in the language, so it is not planned here.
* **Sides: leftovers.** None. A cut `@server let x = ..;` used by code that stays is now a compile error that names it (2026-12-05).
* **Hot reload.** Checked: `rpc_dispatch` finds the program's class from the code that is running it, so a game loaded by a reload loader dispatches to that version's `@rpc` bodies (two versions loaded in turn answered `v1:5` then `v2:5`). The module's statics (`RPC_OUTBOX`, `RPC_RESULTS`, `RPC_NEXT_ID`, `RPC_REMOTE`; `EV_OFF` for events) start empty in a new version unless carried with `HotCode::keep_static` (checked: a queued message is lost on reload, and kept with `keep_static("game", "RPC_OUTBOX")`). Separate hotstate limit found on the way: the host and the game share generic classes by name (`Vec$String`), so a host whose own `Vec<String>` has fewer methods than the game's breaks the game's calls with `NoSuchMethodError`. `HotCode` now notices this (`hot_shadowed`: same-named classes whose bytes differ) and adds it to the error of a failed `call`; the real fix, the game's copy winning, needs a child-first class loader, which HC cannot write yet (`extends` has no `super` calls).

## Considered and declined (kept for the reasoning, not as a TODO)

### `:=` for `let`

Already covered — `let x = ...` already infers the type today, so `:=`
would be a second spelling for something that already exists, not a new
capability. Not worth the syntax surface area/ambiguity (would need to
decide how it interacts with `var`, whether it implies mutability, etc.)
for zero functional gain.

### Collection literal sugar beyond arrays (`{ "key": value }` maps)

No native map type exists — `LinkedHashMap` etc. are reached today purely
through `extern class` (see `hc/Copytool.hotc`'s block-ID mapping for a real
example). A literal syntax needs a real target type to construct into
first; revisit once/if a native `Map<K, V>` (like `Vec<T>`/`Registry<T>`)
gets built, not before. **A real, hand-rolled `HashMap`/`IntHashMap` is now
being designed** — see `COLLECTIONS_IDEAS.md` (spun out 2026-09-15, same
pattern `ECS_IDEAS.md` and `PHOENIX_FLIGHT_IDEAS.md` already established):
`java.util.HashMap` can't just be `extern class`-bound the way `Registry<T>`
avoided doing already, since HC's own generics are monomorphized per
instantiation (real, separate class files, confirmed in the published
jar), not type-erased like `javac` compiles `HashMap<K, V>` — see that doc's
own header for the full reasoning.

### A hand-rolled full borrow checker (lifetimes/regions, not just moves)

Explicitly discussed and declined early on, worth keeping the reasoning
on record rather than re-litigating it: everything in Rust's actual
borrow checker is built around validating memory *lifetimes* — that a
reference never outlives the data it points to. That's a genuinely
multi-year undertaking on its own. What HC has instead (move-checking +
`&`/`&mut` exclusivity, no lifetime/region tracking at all) is a
deliberately smaller, achievable subset: compile-time discipline about
*aliasing and mutation*, sitting on top of the JVM's GC doing the actual
memory-safety work. "Make types work first, memory management is way
easier to just do GC" — the JVM already solves memory safety; adding a
real borrow checker on top wouldn't fix a bug that exists today, since
nothing GC-backed can actually dangle. Not revisiting this.

### Valhalla-esque JVM value types

HC already captures a good chunk of what Valhalla is chasing, just via a
different mechanism: monomorphized generics with real unboxed primitive
fields (verified with `javap` — a `Box<Int>` has a real `public int
value;`, no boxing), and `arena struct` for genuine off-heap value
semantics. Actually targeting JVM-level value types would mean depending
on preview/unstable classfile features from a JDK feature that isn't
fully shipped in mainline OpenJDK yet — directly against the "plain JDK
17 bytecode, nothing exotic" promise the whole Minecraft-modding use case
depends on. Revisit only if/when Valhalla itself ships stably.

### Native concurrency primitives (threads/async as language features)

Mostly unnecessary — `extern class`/`extern interface` already reach
`java.lang.Thread`, `Runnable`, and (JDK 21+) `Thread.ofVirtual()` with
zero new compiler work; `examples/extern_interface.hotc`'s `Runnable`
example basically *is* the threads story already. A native structured-
concurrency/async primitive is its own large design space and nothing
concrete is currently blocked on not having one. Revisit only if a real
program hits something interop genuinely can't reach.

### A custom build tool ("Marshmallow") replacing Gradle, with Maven Central support

Declined, not deferred. A dependency resolver plus a Maven repository
client plus a build task DAG is its own multi-year project — larger in
scope than the compiler itself, and exactly the class of undertaking the
"don't hand-roll a borrow checker" reasoning above applies to just as
much. Gradle already does this job today, including for the real
end-to-end mod build — there's no concrete pain point replacing Gradle
itself would solve. **What the actual underlying want turned out to be**
(a real, reusable `hc` Gradle plugin instead of hand-copying a
`tasks.register('hcCompile', JavaExec) { ... }` block into every
consuming project's `build.gradle`) is built — see `hc-gradle-plugin/`
and the ARCHITECTURE.md's "Gradle plugin" section. That's the right-sized version
of this idea: extending Gradle properly, not replacing it.
