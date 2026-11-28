# Hot Chocolate language provider (spike)

A NeoForge 21.1 language provider, so a Hot Chocolate mod can say `modLoader = "hotchocolate"` and have **no Java entry class**.

```
provider/   the loader (a library jar that goes in the mods folder)
demo/       a mod written only in Hot Chocolate that proves it loads
```

## How a mod uses it

```toml
modLoader = "hotchocolate"
loaderVersion = "[0.1,)"

[[mods]]
modId = "mymod"
# ...

[modproperties.mymod]
entry = "com.example.mymod.hc.hcCompileMerged1"   # the class the Hot Chocolate compiler writes (set with driverPackage)
```

The loader calls these top-level Hot Chocolate functions, each optional, each taking any of an `IEventBus` (the mod bus), the
`ModContainer` and a `Dist`, in any order, or nothing:

* `mod_construct` — always
* `client_construct` — also on a client
* `server_construct` — also on a dedicated server

`@EventBusSubscriber` classes are registered automatically, like with every other loader.

## What is proven

* **NeoForge 21.1.248** (`provider/` + `demo/`): dedicated server and client. `mod_construct` gets the right container, `server_construct`
  runs only on a server and `client_construct` only on a client, and an `@EventBusSubscriber` class is picked up.
* **Forge 1.20.1 / FML 47** (`provider-forge/` + `demo-forge/`): dedicated server, same results. It is a second code base (Forge's
  `IModLanguageProvider` scans the mod file and hands back loaders; the container must be created through the context class loader,
  and must set `contextExtension`). Same `modLoader = "hotchocolate"` and `entry` contract; the toml is `META-INF/mods.toml`.
* Not tried: a Forge client, a real modpack with other mods.

## Running the demos

```
cd provider && ./gradlew build          # provider/build/libs/hotchocolate-loader-0.1.0.jar
cd ../demo && ./gradlew runServer       # or runClient; copies that jar into run/<side>/mods first

cd ../provider-forge && ./gradlew build # provider-forge/build/libs/hotchocolate-loader-forge-0.1.0.jar
cd ../demo-forge && ./gradlew runServer
```

The provider jar must be in the `mods` folder; in a dev run that is `run/<side>/mods`.

## Gradle plugin support

```groovy
hotChocolate {
    driverPackage = 'com.example.mymod.hc'
    loaderEntry = true
}
```

* `./gradlew hcLoaderEntry` prints the `modLoader` line and the `[modproperties.<modid>] entry = "..."` line to paste into the toml.
* `hcLoaderCheck` runs as part of `classes` and fails the build if the toml does not say `modLoader = "hotchocolate"`, has no `entry`,
  or names a class the compile did not write (the message lists the classes it did write).

The plugin does not edit your toml itself: that file is hand-written and carries everything else about the mod.

## Design notes for a release

* **Shared runtime pieces** (the `HcChannel` networking shim today copied into each mod): the provider loads on FML's plugin layer, where
  game classes are not visible, so shared code cannot live in it. It has to be a separate *mod* jar (a companion library mod that
  Hot Chocolate mods list as a dependency), one per loader.
* **Versioning**: FML reads the provider version from `Implementation-Version`; a mod asks for it with `loaderVersion = "[0.1,)"`. Proposal:
  bump the minor when the entry contract changes (new function names or argument kinds), and keep old contracts working within a major.
  The entry class name is compiler output (`driverPackage` + `hcCompileMerged1`), so the compiler version a mod was built with should be
  written to the jar manifest to make mismatches diagnosable.

## Not done yet (what a release needs)

* A Forge client run, and a run inside a real modpack with other mods.
* The companion runtime mod (see above).
* The Gradle plugin published somewhere stable (it resolves through JitPack today).
* A CurseForge project (library category), a licence and per-version uploads: these need an account and a licence decision.
