# hotc-mc: a separated Minecraft/Forge library — ideas

**Note**: this file cites files and "already working" behavior from
`kubejs-aisle-tool`, a separate consumer project not present in this
repo (`McBindings.hotc`, `CopyToolHudOverlay.hotc`, etc. don't exist
here). Treat those claims as unverifiable from this repo alone —
they're real motivation from an external project, not something a
reader here can check.

**Status update, 2026-09-26**: `hotc-mc` (the actual tree this doc proposes) exists now, as a
sibling repo, with the "ready to build today" bindings scaffolded. It's also been verified against
a real Forge 1.20.1 classpath via `Ganache`, a minimal MDK-based testbed — see `hotc-mc`'s own
README for the two real signature bugs that check found and fixed on the first run (`ItemStack`'s
real constructor, `Component.literal`/`translatable`'s real owning type).

`kubejs-aisle-tool`'s own `McBindings.hotc` is already, unintentionally,
step one of this: one file of shared `extern class` bindings + a couple
of small wrapper structs, consumed by every other file in that one
project. "hotc-mc" is what that becomes once it's factored out into its
own tree, shared across *multiple* mod projects instead of copy-pasted
into each one. Kept separate from `IDEAS.md` (language features) and
`DOC_TOOLING_IDEAS.md` (doc tooling) because this is a library/ecosystem
question, not a language-design one — most of these ideas need zero
compiler changes at all.

## The actual blocker, before any of these matter

HC has no notion of "depend on another already-compiled HC library"
today. A directory-mode compile (`hc build src/`) merges every `.hc`
file under one root into a single flat `Program` and compiles it as one
unit — that's *how* `McBindings.hotc` currently gets shared inside one
project (every file in `src/main/hotc/` sees its declarations, no
import needed, per the flat-global-namespace model). There's no
equivalent for pulling in a *second*, separately-versioned source tree
maintained elsewhere, the way a real dependency works.

Two honest paths, worth being explicit about instead of assuming the
nicer one:

- **Near-term, no compiler work — shipped, 2026-09-26.** `hotc-mc` is a
  git repo of `.hc` files a mod project vendors (submodule, or a plain
  copy), and `hc-gradle-plugin` now has the `sourceDirs` (plural)
  option this entry originally proposed: `sourceDirs file('src/main/hc'),
  file('../hotc-mc')` merges both trees into ONE compile, one flat
  namespace, no `extern class` bridging between a project's own code
  and the vendored library — see `ARCHITECTURE.md`'s own "Gradle
  plugin" section for the real design (staged-by-position subdirectories
  under one temp root, collision-free) and its end-to-end verification.
  Every consuming project still compiles hotc-mc's source *together
  with* its own every time; there's no separately-published artifact,
  just a shared source tree with a version tag.
- **Real dependency, later**: HC would need something like "compile
  this tree once, emit both the `.class` files and a manifest of
  `extern class`-shaped declarations another compile can import" — a
  genuinely new compiler feature (closer to a package/module system
  than anything in `IDEAS.md` today). Worth wanting eventually; not
  worth blocking the library on.

Everything below assumes the near-term path.

## Ready to build today — zero new compiler features

These are all just more `extern class`/struct/fn declarations following
patterns this project's own port already proved out, factored into a
shared location instead of copy-pasted.

- **Correction, 2026-09-29: the *lazy* `extern class` form does NOT
  exist in `selfhost/` (the active compiler) — this bullet was wrong.**
  `extern class PoseStack = "com.mojang.blaze3d.vertex.PoseStack";` —
  no body at all — only ever worked in the now-retired Kotlin compiler
  this doc's original bullet was describing; `hotc-mc`'s own README.md
  already disclosed this once the actual tree got built, and it was
  re-confirmed directly this session (`extern class JMath =
  "java.lang.Math";` is a real parse error today: "unexpected token
  ';'"). So every `hotc-mc` binding, today, still needs the explicit,
  hand-written method table this bullet was trying to avoid — that's
  genuinely more boilerplate, not less, and worth wanting as its own
  real compiler feature (classpath-reflected member resolution on
  first use, cached) if the hand-transcription pain ever gets bad
  enough to justify the `Checker`/`Codegen` work. Until then: write the
  explicit signature, let `verify_extern_signature` (real, already
  shipped, unconditional over every declared extern method — see
  `Codegen.hotc`'s own `compile_program`) catch a wrong one against a
  real classpath via `Ganache`, same discipline that already found and
  fixed the `ItemStack`/`Component` bugs `hotc-mc`'s own README
  documents.
- **Organized bindings, not `mc.core::X` imports.** HC has no import
  statement to organize around (flat global namespace, by design) —
  "organize by use, not by Mojang's package hierarchy" is still the
  right call, but it means splitting `hotc-mc` into multiple *files*
  (`entity.hc`, `item.hc`, `render.hc`, ...) for human navigation, not
  multiple importable namespaces. Same convention `McBindings.hotc`
  already loosely follows with its `--- section ---` comment dividers.
  `import mc.client::*;`-shaped syntax keeps showing up unprompted in
  brainstormed examples — worth treating as a real signal that a shared
  library changes the calculus here (see `IDEAS.md`'s new "A minimal
  import/visibility system" entry) rather than dismissing it outright,
  even though it's not how HC works today.
- **Client/server context types, mostly already the pattern.**
  `McBindings.hotc` already declares `Level`/`ClientLevel`/`LocalPlayer`
  as separate `extern class` aliases, not one generic `Level`. Extending
  that split to `ServerLevel`/`ServerPlayer` and writing APIs that take
  the specific one (`fn give_item(player: &ServerPlayer, ...)`) needs no
  new mechanism, just more declarations — genuinely cheap, genuinely
  useful, do this early.
- **Resource IDs as a real type.** `extern class ResourceLocation` +
  a `new(namespace, path) -> Self` constructor already exists
  (`McBindings.hotc`). No `id!("mod:name")` literal macro (HC has no
  macro system, see below) — but `ResourceLocation::new("my_mod",
  "my_machine")` at every call site is exactly as safe, just without
  the shorthand.
- **Text/Component builder.** A fluent wrapper (`text("Hello").
  color(...).bold()`) is the exact same pattern this session's own
  `CreativeModeTabBuilder` binding already used for a real Forge
  builder class — either wrap `Component`'s real builder machinery, or
  a plain HC struct accumulating state with chained methods. No new
  compiler feature.
- **Rendering utilities.** Not speculative — `RenderUtil.hc`/
  `CopyToolSelectionRender.hc` already exist in this exact project doing
  exactly this (wrapping `PoseStack`/`VertexConsumer` calls into plain
  HC fns). `hotc-mc` factoring these out generically (box/line/text
  helpers, a `SelectionRenderer` wrapping a `BlockRegion`) is following
  an already-proven pattern, not inventing one.
- **BlockState/Tags/capabilities helpers.** Plain extern-method wrapping
  the same way everything else in this project's bindings already
  works. "Safe typed access" for `BlockState.getValue(Property<T>)`
  will have the same "explicit `as` cast at the call site" ergonomics
  every other generic Java method in this project already has (erasure
  to `Object`, no way around it) — worth being honest that this won't
  feel magically nicer than the rest of HC's Java interop, just as
  consistent as it.
- **Debug helpers** (`debug.draw_box`, `debug.toast`) — pure library
  code on top of the rendering utilities above plus a scheduled-clear
  (see tick scheduling below). Nothing new.
- **Input handling** (key presses, text input). Not a language feature —
  `KeyMapping`/`InputConstants`/`Options` are ordinary extern bindings,
  same shape as everything else here, plus a thin ergonomic wrapper
  (`Input::is_key_down(Key::W)`). Belongs here, not in `IDEAS.md`.
- **Events, already fully working today** — not actually a gap. Real
  Java annotations (`@"net.minecraftforge.eventbus.api.SubscribeEvent"`
  on a plain top-level `fn`, `@Mod.EventBusSubscriber` on the class)
  already do the *entire* job, demonstrated live in this project's own
  `Structruretokubejsaisles.hc` (`on_common_setup`/`on_add_creative`).
  There's no Forge registration machinery left to hide — `hotc-mc`'s
  job here is just providing the Event `extern class` bindings
  themselves (`PlayerTickEvent`, etc.), not new sugar.
- **Correction, 2026-09-29: `SimpleChannel.registerMessage` is BLOCKED, not
  "mostly already working."** This bullet's "already proven working end to
  end" claim is about `kubejs-aisle-tool`'s own port — an external project
  not present in this repo (see this doc's own top-of-file note), almost
  certainly built against the now-retired Kotlin compiler, not `selfhost/`.
  Confirmed directly against the real signature (`javap` against the real
  Forge-patched class): `SimpleChannel::registerMessage(int, Class<MSG>,
  BiConsumer<MSG,FriendlyByteBuf>, Function<FriendlyByteBuf,MSG>,
  BiConsumer<MSG,Supplier<Context>>)` needs a real `java.lang.Class<MSG>`
  VALUE (a Java `MyPacket.class` literal) — and `selfhost/` has NO way to
  produce one from ordinary expression code today. `class("binary.Name")`
  (`Parser.hotc`'s own `annotation_value`) only exists inside ANNOTATION-
  VALUE grammar, never as a general `Expr` — confirmed directly reading
  that function. So `registerMessage` can't be called at all yet, not
  "just needs an ergonomic wrapper" — the real, scoped compiler feature
  this needs FIRST is class literals as a general expression (`Foo.class`-
  shaped, real `LDC` of a `Class` constant), a genuinely separate, smaller
  ask than `@packet`'s own registration-boilerplate-synthesis idea below
  (which still can't help until THIS exists either, since its own
  synthesized call would hit the same wall). `NetworkRegistry::
  newSimpleChannel` itself needs no `Class` value and could be bound today
  (`ResourceLocation` + `Supplier<String>` + two `Predicate<String>`s, the
  latter needing its own small `extern interface` -- erasure-shaped,
  same as `PhoenixSupplier`/`PhoenixFunction` already are), but a channel
  with no way to register a message on it isn't worth shipping alone.
- **BlockRegion, partially.** `BlockRegion::between/volume/contains/
  center` are ordinary struct + method code, buildable today. `for pos
  in region` is the one piece that ISN'T free: `Stmt.For`'s iterable is
  only ever an `Expr.Range` or a real array today — there's no custom
  iterator protocol, so a struct can't make itself loop-able. The
  honest v1: `region.blocks() -> [BlockPos]` (materializes a real array
  up front) and loop over *that* — correct today, just not memory-free
  for a huge region. A real iterator protocol is a language feature,
  not a library one; log it as its own `IDEAS.md` entry if it's worth
  wanting (`for x in custom_iterable { }`, needing a new `Iterable`-
  shaped interface contract the checker recognizes for `for`, not
  something `hotc-mc` can add by itself).

## Needs a specific new compiler feature first

These are genuinely good ideas the user's list correctly identified —
but each one is a compiler-feature request wearing a "library idea"
costume, the same way `@must_use`/`@derive`/`@requires`/`@ensures` each
needed real, individually-designed `Checker`/`CodeGen` support before
they existed. Worth logging honestly as compiler work in `IDEAS.md`,
not silently assumed as part of "just write the library."
**Correction, 2026-09-29**: every "`@entry`-sized"/"same shape as
`@entry`" comparison below is wrong — `@entry` does NOT exist in
`selfhost/` at all (confirmed directly: zero occurrences anywhere in
that tree). It was apparently only ever a feature of the retired Kotlin
compiler, the same category of stale assumption this doc already had to
correct for the lazy `extern class` form and (see the "Typed NBT
serialization" entry below, re-corrected for the SECOND time) for
`@serializable`, which also does NOT exist. The REAL precedent for "a
new directive triggers bespoke `Checker`/`Codegen` synthesis" is
`@must_use`/`@derive`/`@requires`/`@ensures` — all of which DO exist
and DID each need exactly this kind of individually-designed support.

- **Class literals as a general expression — SHIPPED, 2026-09-29.** Found
  chasing `hotc-mc`'s own networking entry above -- `SimpleChannel::
  registerMessage` needed a real `java.lang.Class<MSG>` argument and there
  was no way to produce one. Real `Expr::ClassLit { binary_name: String }`
  node now exists (`Ast.hotc`), parsed in `Parser.hotc`'s own `primary()`
  via the same `CLASS` token/grammar shape `annotation_value`'s own
  `AnnValue::AnnClass` already used (promoting that same capability to
  general expression position, not a second syntax); `Checker.hotc` gives
  it the same `TyUnknown` escape hatch `NullLit` gets; `Codegen.hotc` emits
  a real `LDC` of a `Type` constant. See `ARCHITECTURE.md`'s own "Class
  literals as a general expression" section for the full writeup and
  `examples/class_literal.hotc` for live verification. Turned out to
  ALSO resolve plain HC struct names (not just Java `extern class` binary
  names), which is what let `@packet` below turn out to need no compiler
  work at all either.
- **`@item("name", "RetType", "CastType")`-style registration attributes —
  SHIPPED, both halves, 2026-09-30.** The "buildable-today equivalent" this
  entry used to cite (`items.register("copy_tool", || Item::new(...) as
  JObject)`) was aspirational when this pass started — `hotc-mc` had zero
  `DeferredRegister`/`RegistryObject`/`ForgeRegistries` bindings and `Item`
  had no constructor. Built for real: `hotc-mc/registry.hc`/`item.hc`'s own
  `Item::new(props: ItemProperties)`, verified against a REAL running Forge
  dedicated server (`Ganache.java`'s constructor drives the real
  registration; the registered `Item`'s own `getDescription().getString()`
  printed `item.ganache.copy_tool`). One real bug found the same way every
  prior generic-Java-API binding in this tree has: `RegistryObject<T>.get()`
  erases to plain `Object`, not `T` — fixed to `-> JObjectItem`, explicit
  cast at the call site.

  Then the directive itself, in `selfhost/parser/Parser.hotc`'s own
  `item_registration_fns` — pure parse-time AST desugaring, zero `Checker.
  hotc`/`Codegen.hotc` changes, the same "wrap, don't rewrite" style
  `@derive`/`@serializable` already established. A whole-program-
  aggregation design (mirroring `@gpu`'s own `rewrite_gpu_fns`, collecting
  every `@item`-tagged fn and auto-synthesizing a "register everything, then
  call `ITEMS.register(bus)`" driver) was considered and explicitly
  rejected: it would need a new `Program` field threaded through `merge_
  program` and every `Program{}` literal site, AND the synthesized driver's
  own `bus` param would need a hotc-mc-specific type name hardcoded into the
  compiler — buying automation at the cost of MORE library-specific
  coupling, the wrong direction. Shipped instead: `@item("copy_tool",
  "RegistryObjectItem", "JObjectItem")` — fully generic, all three strings
  real arguments (return-type and cast-type both required since `check_fn`
  has no return-type inference — an omitted `-> Type` always means `Unit`).
  The compiler never reads or hardcodes any hotc-mc type name anywhere,
  only the fixed convention that a top-level static named `ITEMS` exists.
  `item_registration_example.hc`'s own `register_copy_tool` is now the
  sugared `copy_tool` fn; re-verified against the real dedicated server,
  identical output to the hand-written version it replaced. Verified in
  isolation too (`examples/item_directive_demo.hotc`, no Forge classpath
  needed) that the synthesized lambda genuinely gets invoked, not just
  built and discarded.
- **Trailing-block DSL syntax — SHIPPED, 2026-09-30.**
  `receiver.method(args) { stmts }` (or bare `receiver.method { stmts
  }`, no parens at all) now desugars to `receiver.method(args, || {
  stmts })` — a zero-param trailing lambda appended as the last
  argument, removing the `||` ceremony for the real "supplier"/
  "runnable" shape every registration-style call needs
  (`DeferredRegister::register`, `SimpleChannel::registerMessage`,
  ...). Added in `Parser.hotc`'s own `postfix_loop` (its `DOT` branch),
  guarded by the same `no_struct_lit` flag `if`/`while`/`for`
  conditions already set — a real, reproduced self-hosting failure
  found wiring this up: without that guard, `if x.enabled { ... }`
  wrongly consumed the `if`'s own BODY block as a trailing lambda on
  the condition. Verified with `examples/trailing_block_demo.hotc`
  (both the parens+trailing-block and bare-method forms match their
  explicit `|| { ... }` equivalents; the if-condition ambiguity case
  is covered too). Real, disclosed scope cut: only the postfix
  `.method` path (not bare `Call`/`SafeCall`), zero-param only (no
  Kotlin-style implicit `it`). No real "before" hand-written call site
  remained in `hotc-mc` to convert as a payoff demo by the time this
  landed — `@item(...)`'s own sugar already replaced the one candidate
  (`item_registration_example.hc`'s `register_copy_tool`) — but any
  future hand-written registration a real mod adds gets this for free.
- **`@packet("selection")` auto-registering networking — MOVED, this needs
  NO compiler feature after all (2026-09-29, third correction, this one
  final).** Designing this properly ran into a real problem: synthesizing a
  `SimpleChannel::registerMessage(...)` call from inside the COMPILER would
  mean `Codegen.hotc` itself has to know about `SimpleChannel`/
  `registerMessage`/functional-interface shapes — Minecraft-specific names
  that belong in `hotc-mc`, not the general-purpose compiler (the exact
  smell the "Typed NBT serialization" entry below already warns against).
  But investigating that turned up the real answer: `class("binary.Name")`
  (this session's own class-literal feature) already resolves a PLAIN HC
  struct's own name, not just a Java `extern class` binary name — confirmed
  live (`class("MyPacket") as JClass` on a real HC `struct MyPacket { ... }`
  gives a real, working `Class` object; `getName()`/`isInstance()` both
  correct). So `channel.registerMessage(id, class("SelectionPacket"),
  |pkt, buf| { (pkt as SelectionPacket).encode(buf); }, |buf| {
  SelectionPacket::decode(buf) as JObject }, |pkt, ctx| { (pkt as
  SelectionPacket).handle(); })` is ALREADY ordinary, valid HC code, using
  only primitives that already shipped this session (class literals,
  block-bodied lambdas, the real `hotc-mc` `SimpleChannel` binding). Zero
  new `Checker.hotc`/`Codegen.hotc` work, zero Minecraft-specific compiler
  knowledge. This belongs back up in "Ready to build today" — what's
  actually missing is purely a real, worked `hotc-mc` example/helper
  showing this shape end to end, library-level ergonomics, not compiler
  work. See `hotc-mc`'s own `packet_example.hc`.
- **Typed NBT/buffer serialization — SHIPPED, 2026-09-29 (parameterized, the
  right way).** After three flips on whether `@serializable` existed at all
  (it didn't, until this pass), it's real now, and it's the parameterized
  version this entry itself asked for: `@serializable("Target")` takes the
  target type as a real string argument, and the compiler only ever knows
  ONE fixed, generic naming convention (`write<Type>`/`read<Type>`) —
  never a hardcoded `"FriendlyByteBuf"` (or `"CompoundTag"`) name inside HC
  itself. See `ARCHITECTURE.md`'s own updated `@serializable` section for
  the full design and `examples/serializable_demo.hotc` for a live, real
  round-trip proof. `CompoundTag` support (this entry's own original
  motivating second case) now falls out for free, exactly as hoped: any
  target type — `FriendlyByteBuf`, `CompoundTag`, a plain HC adapter struct,
  anything — works identically, as long as it exposes (or adapts to) the
  fixed convention. `hotc-mc`'s own side of this — a real `FriendlyByteBuf`
  adapter struct/extern class, verified against the real Forge classpath —
  is the one piece not built yet; see the "further work" note this entry
  leaves for that.
- **`Ticks`/`Degrees`-style unit literal syntax (`20.ticks`) — SHIPPED,
  2026-09-30.** Turned out to need ZERO lexer changes (confirmed
  directly, not guessed): the lexer's own `number()` only ever consumes
  `.` as a decimal point when a digit follows it, so `20.ticks` already
  lexed as `INT(20)`, `DOT`, `IDENT(ticks)` — a guaranteed compile
  error before this (`Int` has no real fields, ever), never a case that
  used to compile. The real work was a new whole-program AST rewrite
  pass (`Driver.hotc`'s own `rewrite_unit_literals`, the same
  exhaustive shape as the existing `fold_consts` pass) recognizing a
  `FieldAccess` whose base is SYNTACTICALLY a numeric literal and whose
  field names a real one-param top-level fn of the matching type,
  rewriting it to an ordinary call — `20.ticks` becomes `ticks(20)` for
  an already-shipped `unit Ticks(Int);` declaration. Real, disclosed
  scope cut: literal bases only (`(a + b).ticks` doesn't work, matching
  Rust's own `20u32`-style literal-only suffix precedent). Verified
  with `examples/unit_literal_demo.hotc` — `Int` and `Double` unit
  bases, arithmetic on the results, and confirmation that an ordinary
  string method call (`s.length()`) is completely unaffected. `Blocks`
  specifically isn't a natural fit for this (a block position is a
  3-tuple, not a scalar) — this entry always meant scalar units like
  `Ticks`/`Degrees`.

## Further out, and worth knowing the real constraints up front

- **Arena-backed render buffers are blocked on a JDK version conflict,
  not effort.** `arena struct` already exists in HC (`Ty.Arena`, real
  Project Panama-backed off-heap memory) — but running a program that
  actually uses one needs JDK 22+, and `hc run` shells out to a
  separate `java` for exactly that reason. Forge 1.20.1 mods run under
  JDK 17. That's a hard version floor, not a tuning problem: zero-GC
  render math via `arena` genuinely can't work inside a Forge-1.20.1
  mod's own render path today, no matter how good hotc-mc's wrapper
  code is. Revisit once/if a mod target moves to a JDK-21+-compatible
  Minecraft version.
- **Hot-reload — SHIPPED, 2026-09-30, real but narrower than "change
  anything instantly," exactly as scoped.** Two decoupled pieces, proven
  end to end:
  - `hc --watch <path>` (`selfhost/Driver.hotc`'s own `run_cli`) — compiles
    once, then polls every watched source file's mtime and recompiles on
    change, forever; a compile error is caught and printed, never kills
    the session. Never combined with `run`'s own execute spawn (the real
    target here is a SEPARATE, already-running JVM, not a fresh child
    process per recompile).
  - `hotreload/HcHotReloadAgent.hotc` — a real `-javaagent`, written in
    plain HC (dogfooding real `Byte`/`[Byte]` support and the `extern
    class X = "..." interface { ... }` marker for
    `java.lang.instrument.Instrumentation`, a real JVM interface). Polls
    the same output directory `hc --watch` rewrites, calling
    `Instrumentation.redefineClasses` on anything that changed.
  Standard JVM class redefinition (the only hot-swap mechanism available
  without a patched JVM like DCEVM) can only swap *method bodies* — it
  can't add/remove fields or change a method's signature, and this never
  pretended otherwise: a shape-changing edit is caught and logged
  (`'<Name>' changed shape, can't hot-swap live (...) -- restart
  needed`), not silently dropped or crashed. Verified in complete
  isolation (a plain throwaway looping HC program, no Minecraft at all):
  a body-only edit took effect live with no restart; a follow-up
  signature-changing edit correctly failed with the message above while
  the process kept running on its old code. Real, disclosed compiler
  bugs found and fixed getting here (both real gaps unrelated to the
  feature's own design, not workarounds): `real_method_key`
  (`Checker.hotc`) never learned the primitive `byte`/`char` JVM Class
  names, breaking real-signature verification for any `byte[]`/`char[]`-
  involving extern method; `gen_enum` (`Codegen.hotc`) always declared an
  extern-class-typed enum variant field with a bogus descriptor,
  breaking `Option<SomeExternAlias>` specifically.
  **Phase 3 — SHIPPED, 2026-09-30, verified against a real running
  server, not just in isolation.** `Ganache`'s own `build.gradle` wires
  `hc-hotreload-agent.jar` into the `server` run config's own JVM via
  `RunConfig.jvmArg` (a real ForgeGradle-6.0.54 method, confirmed via
  `javap`), watching `build/hc-classes` — the exact directory `hc-
  gradle-plugin`'s own compile task writes to. `Ganache.java` gained a
  5-second server-tick probe logging `ganache_hc_test()`'s own current
  return value, so a live edit is directly observable in the running
  server's own log. Real end-to-end proof: started `runServer`, edited
  `ganache_hc.hotc`'s own body (no shape change), recompiled via the
  `hcCompileMerged1` Gradle task alone — no restart — and the agent
  redefined the running classes within its poll window; the server's
  own log switched to the new text within seconds. See `Ganache`'s own
  `hotreload/build.md` for rebuilding the agent jar itself.
- **Native Mixin support is at a different scale than everything else
  here** (it has since shipped, and its backlog entry in `IDEAS.md` is gone):
  the pragmatic version compiles HC syntax down to real,
  standard `@Mixin`-annotated output the existing SpongePowered Mixin
  framework already processes, not a from-scratch ASM bytecode-
  patching engine living inside HC's own compiler. The latter is
  roughly "reimplement Mixin," an undertaking on a completely
  different scale from anything else in either ideas file.
  **Update, 2026-09-26**: the pragmatic version is no longer
  speculative — a real HC-authored `@Mixin` class (`Batter`'s own
  `HcServerMixin.hotc`) genuinely loads and fires inside a live
  Fabric 1.21.1 dedicated server, alongside a Java-authored one
  targeting the identical method, confirmed via the actual server log
  (not just a classfile-shape check). See `IDEAS.md`'s own entry for
  the two real compiler gaps (impl-method annotations, annotation
  retention policy) closed to get there.

## Bottom line

**Updated 2026-09-30**: every item this doc ever flagged as "needs a
specific new compiler feature first" has shipped (`@serializable`,
class literals, `@item(...)`, trailing-block DSL sugar, postfix
unit-literal syntax) — see each entry's own status line above. Note the
*lazy* `extern class` form named in an earlier version of this section
as "the biggest single unlock" does NOT exist in the current compiler
(confirmed directly, see `hotc-mc/README.md`'s own "Why explicit-
signature externs, not the lazy form" section) — every binding in
`hotc-mc` uses the explicit-signature form, hand-typed method tables,
by necessity rather than choice. `hotc-mc`'s own real coverage
(resources, client/server context, text, rendering, items/blocks,
entities, damage sources, input, tags, networking/packets, typed
serialization, item registration) plus every compiler-side sugar this
doc ever asked for are now real and verified end to end (several
against a live running Forge dedicated server, not just compiled) —
the actual remaining gap for porting a real mod is `hotc-mc`'s own
binding BREADTH (recipes, loot tables, sounds, capabilities, creative
tabs, more block/entity behavior), not compiler features.
