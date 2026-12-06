# hc-hotreload

Phase 2 of the hot-reload feature `HOTC_MC_IDEAS.md`'s own "Hot-reload" entry
scopes out (phase 1, `hc --watch`, ships in `selfhost/Driver.hotc` itself —
run `SelfhostCLI --watch <path>` to recompile on every source change). This
directory holds the OTHER half: `HcHotReloadAgent.hotc`, a real JVM
`-javaagent` that lives *inside* an already-running process (a Forge/Fabric
dev server, or any other long-lived JVM) and calls
`Instrumentation.redefineClasses` whenever a `.class` file `hc --watch` keeps
rewriting actually changes on disk — swapping a running method body live, no
restart.

Written in plain HC, not Java — dogfooding this compiler's own real `Byte`/
`[Byte]` support (shipped 2026-09-16) for `Files.readAllBytes`/
`ClassDefinition`'s own `byte[]` param, and the `extern class X = "..."
interface { ... }` marker (see `hotc-mc`'s own `render.hc`/`VertexConsumer`)
for `java.lang.instrument.Instrumentation` — a real JVM interface, not a
class.

**Changed class shapes:** this agent cannot do those (the JVM rejects them). For state that must survive a changed struct, use the `hotstate` stdlib module (`stdlib/README.md`): it loads each rebuild in a new class loader and copies the live objects across by field name.

## Real, disclosed scope (verified, not just claimed)

- **Works**: a body-only edit (tweak a calculation, change a string, add a
  local variable) takes effect in the already-running JVM the moment `hc
  --watch` finishes rewriting the `.class` file — no restart.
- **Doesn't work, and fails loudly rather than silently**: adding/removing a
  field, adding/removing/changing a method's signature — anything that
  changes the class's own shape. Standard JVM class redefinition
  (`Instrumentation.redefineClasses`) rejects this at the JVM level
  (`UnsupportedOperationException`, wrapped as a plain `RuntimeException`);
  the agent catches it, logs `'<Name>' changed shape, can't hot-swap live
  (...) -- restart needed`, and keeps watching rather than crashing.

Both verified end to end in complete isolation (a plain throwaway HC program
looping and printing a string, no Minecraft involved): a body-only edit to
its own `compute()` fn changed the running output from `v1` to
`v2-HOT-RELOADED` live; a follow-up edit changing `compute`'s own signature
correctly failed with the message above, leaving the process running
unharmed on its old code.

## Building the agent jar

```bash
# Compile the agent itself (produces HcHotReloadAgent.class plus whatever
# generic helper classes it needed -- Option$..., Vec$..., etc. -- ALL of
# them need to go in the jar, not just the entry class).
java -cp "<hc classpath>" SelfhostCLI hotreload/HcHotReloadAgent.hotc

# A real java.lang.instrument agent manifest -- Premain-Class is the one
# required entry; Can-Redefine-Classes isn't strictly required for
# redefineClasses itself to work, but is the conventional, honest thing to
# declare for an agent whose whole job is redefining classes.
cat > MANIFEST.MF << 'EOF'
Manifest-Version: 1.0
Premain-Class: HcHotReloadAgent
Can-Redefine-Classes: true
EOF

jar --create --file hc-hotreload-agent.jar --manifest MANIFEST.MF *.class
```

## Wiring into a running JVM

Add to the target JVM's own launch args:

```
-javaagent:<path-to-hc-hotreload-agent.jar>=<path-to-watch>
```

`<path-to-watch>` is the SAME output directory `hc --watch`/`hc-gradle-
plugin`'s own `ext.outputDir` writes to (`build/hc-classes` by default) — the
one piece of config `premain`'s own `agentArgs: String` param needs.

For a real Forge dev server (`Ganache`'s own `runServer`/`runClient`
ForgeGradle tasks), this means adding that `-javaagent:...` flag to those
tasks' own JVM args (ForgeGradle's `minecraft { runs { ... } }` DSL) — real
wiring/end-to-end proof against an actual running Forge server is real
follow-up work, not yet done (the mechanism itself is proven in isolation
above; only the ForgeGradle-specific JVM-args plumbing remains).

Run `hc --watch <path>` (or the Gradle task built on it) alongside the
already-running, agent-attached JVM, in its own terminal. Edit a `.hc`/
`.hotc` file's method body, save — the watch loop recompiles, the agent
notices the changed `.class` file within ~500ms and redefines it live.
