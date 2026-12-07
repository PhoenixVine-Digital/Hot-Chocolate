# The `hc` Gradle plugin, written in Hot Chocolate

`src/main/hc/HotChocolatePlugin.hotc` is the plugin (it replaced a Kotlin file of the same name, `HotChocolatePlugin.kt`): the `hc` plugin, the `hotChocolate { }` block (`compilerHome`, `version`, `outputDir`, `driverPackage`, `loaderEntry`, `source`, `sourceDir`, `sourceDirs`, `side`), the per-source `hcCompile*` tasks, the Java-plugin wiring, and the Minecraft loader tasks (`hcLoaderEntry`, `hcLoaderCheck`). It has no Java or Kotlin source. `build.gradle.kts` here compiles it (the `compileHc` task) with the compiler's own checked-in bootstrap, `../selfhost/bootstrap`, with the Gradle API on `--classpath` so the `extern` declarations are checked against the real Gradle classes; the classes that compile writes are the module's main output, which `java-gradle-plugin` packages and publishes like any other plugin. So everything that used the Kotlin plugin uses this one: a game's `includeBuild` of this checkout (Marshmallow, Harmonic Foundry, Taffy), the installer's Maven repository (`gradle/installer.gradle.kts`), and JitPack.

It needs the compiler as it is after the changes described under "What the language needed" below (the `Bool` and varargs descriptors, nullable field assignment, and the stricter extern check): change the compiler in a way that breaks it and `compileHc` fails here, before any game builds.

## Checking `extern` declarations against your libraries

`classpath(...)` in the `hotChocolate { }` block takes jars, folders or a configuration; the compiler checks every `extern class` method, constructor and field against the real classes there, so a wrong signature fails the build instead of failing with `NoSuchMethodError` at run time. The JDK's own classes are always checked.

```
hotChocolate {
    classpath(configurations.compileClasspath)   // or file("libs/some.jar")
    source(file("src/main.hotc"))
}
```

It is resolved when the compile task runs, so a configuration is fine. To write the declarations in the first place, `hc bindgen <class> --classpath <jar>` prints them. Checked with a scratch project: the right declaration compiles, and a wrong parameter type fails with `declared 'triple' doesn't match any real overload`. Not checked: a Minecraft-sized classpath (it may report real mismatches in an existing set of bindings, which is the point, but also takes longer).

## What was checked

A project made by Marshmallow's New project wizard, built with this plugin from a local Maven repository instead of the Kotlin one (Gradle 8.14):

- `plugins { id("hc") }` and `hotChocolate { compilerHome = file(...); sourceDir(...) }` in a Kotlin build script; `./gradlew build` compiles the game, and the Java plugin's `compileJava`, `processResources` and the `--classpath` argument all follow.
- The compile output has the same 222 files as with the Kotlin plugin; the only differences were the compiler's own stdlib files, which come from the compiler jar, not the plugin.
- `sourceDirs(file(...), file(...))` with `driverPackage`: the folders are staged and compiled, and the driver class lands in the package.
- `loaderEntry = true`: `hcLoaderEntry` prints the entry line, `hcLoaderCheck` passes, and fails with the same messages as the Kotlin version for a wrong loader, a missing entry and a missing class.
- Several `source(file)` calls: compiled in order, each task depending on the one before.

Not checked: the `version = "..."` mode (resolving the compiler from JitPack; the coordinates in the file are the old ones and the repository has since been renamed), other Gradle versions, and a build with several projects.

## Building it

`./gradlew :hc-gradle-plugin:jar` in the HotChocolate folder. The compile needs the Gradle API on the compiler's `--classpath` (the checker reflects over every method of `Project`, which reaches Groovy), so the build gives it `gradleApi()` and `localGroovy()`. Run by hand, the compile is:

```
java -cp "<seed>;<asm jars>" SelfhostCLI --classpath "<gradle api and groovy jars>" hc-gradle-plugin/src/main/hc
```

from an empty folder with `stdlib/` copied next to it, which writes the classes there.

## What the language needed

Writing the plugin turned up gaps in the language. They are fixed in the compiler (`selfhost/`), each with a program in `examples/` that checks it:

| Gap | Now | Example |
| --- | --- | --- |
| `Bool` was a JVM `int` in a method's descriptor, so a build script's `loaderEntry = true` did not type-check. | A `Bool` parameter or result of a struct's or interface's method is a `boolean`. (Fields, constructors, top-level functions and static methods are unchanged.) | `gap_java_methods.hotc` |
| No Java varargs: `sourceDirs(a, b, c)` needed one method per number of folders. | A method marked `@"java.lang.SafeVarargs"` is a varargs method; its last parameter, an array, is what the caller writes as `a, b, c`. | `gap_java_methods.hotc` |
| A value could not be assigned to a nullable field (`field: JFile?`). | `T` is assignable to `T?` in a field, as it already was for an argument. | `gap_nullable_field.hotc` |
| `String.compareTo` was not built in (nor were `compareToIgnoreCase`, `equalsIgnoreCase`, `startsWith`, `endsWith`, `lastIndexOf`, `replace`, `repeat`). | They are. | `gap_string_methods.hotc` |
| No empty array literal. | `[] as [T]` is an empty array of the stated type. | `gap_empty_array_cast.hotc` |
| The extern check skipped any method with a `&dyn Interface` parameter, so a wrong declaration of one (`Project.copy` returning `Object`) compiled and failed at run time with `NoSuchMethodError`. | The `&dyn` parameter is checked as the Java interface it binds to. | the check is in `Checker.hotc` (`declared_type_to_key`) |

One thing I first listed as a gap was not: string literals do support `\"`, `\\` and `\n`. A literal `{` still has to be written `\{`, which is what I had tripped over.

Still true, not a gap: a lambda must be written directly as the argument of an `extern` call, takes untyped parameters, and captures references (`&x`) as often as needed; a value captured by value is moved once. A public field of a struct is visible to Java next to its getter, so the extension's fields are named differently from its Gradle properties (a Kotlin build script would pick the field).

## Checked after it replaced the Kotlin plugin

- `./gradlew :hc-gradle-plugin:jar`: the jar holds `META-INF/gradle-plugins/hc.properties` and the HC classes.
- Marshmallow's tests, Harmonic Foundry's self-tests and the Taffy sample all build through their `includeBuild` of this checkout with it.
- `./gradlew packageMsi` publishes it into the installer's repository, and a project built against that repository compiles to the same 222 files as with the Kotlin plugin.

Not checked: JitPack itself (it builds this module the same way, but I have not run a JitPack build) and the `version = "..."` mode.
