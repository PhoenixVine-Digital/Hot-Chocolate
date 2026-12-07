# The bootstrap seed

`selfhost/bootstrap/` holds the compiled classes of the Hot Chocolate compiler itself. The compiler is written in Hot Chocolate (`selfhost/**/*.hotc`), so something has to run it the first time: these checked-in classes are that something. The build puts this folder on the classpath and folds it into the jar (see the top of `build.gradle.kts`). There is no Java or Kotlin source in the compiler.

- `SelfhostCLI.class` is the whole compiler in one flat class: lexer, parser, checker, code generator and command line.
- `hc/selfhost/**` are the module classes (`CodeGen` and the AST and type structs).
- The classes in the top folder (`Vec$String.class`, `Option$Expr.class`, ...) are the generic instantiations the compiler uses.

## Rebuilding it after changing `selfhost/`

This was checked on 2026-11-27 (the change that removed `CodegenShim.java`).

1. Copy the repository (without `build/` and `.git`) to a scratch folder, so a failed rebuild cannot damage the checked-in seed.
2. In the scratch folder, with the current compiler jars (the folder `build/install/hotchocolate/lib` after `./gradlew installDist`) on the classpath, run:

   ```
   java -cp "<lib>/*" SelfhostCLI run selfhost
   ```

   This runs `TestDriver.hotc`, which compiles the compiler's own sources (with the standard library from `stdlib/` next to where you run it) and writes the result into the current folder: `SelfhostCLI.class` (the flat compiler, built by `run_selfcompile_cli_prep` in `Driver.hotc`), the module classes under `hc/`, and a lot of test output classes you do not want (`Animal.class`, `SelfhostDemoProgram.class`, ...).
3. Take from that output only the classes that already exist in `selfhost/bootstrap/` (same relative path) and copy them over the seed. A class the run did not rebuild stays as it was.
4. Check the result before keeping it:
   - **Runs without the old jar.** Put the new seed folder and only the ASM jars (`asm-*.jar` in `lib`) on a classpath, and compile and run a small program with `java -cp "<seed>;<asm jars>" SelfhostCLI hello.hotc`.
   - **Fixed point.** `run selfhost` compiles the *new* sources with the *old* compiler and then runs that program, which builds the output with the *new* code generator; so the output of step 2 is already the new compiler. Check it by building once more with it as the seed (step 3's folder, then step 2 again): the second round's `SelfhostCLI.class` and module classes must be byte-for-byte the first round's. When the change alters the code the compiler generates (a descriptor, an access flag), the output differs from the *old* seed in exactly those places and nowhere else.
   - **Same behaviour as before.** Run every program in `examples/` (`SelfhostCLI run <file>`) with the old and the new compiler and compare what they print and their exit codes. Expect differences only for programs that print timings or race, and for programs that use what the change added. (Compiling and comparing the class files is the check when the change should not alter them.) Programs that fail under both (`bad_test.hotc`, `dup_decl_error`, and so on) are meant to.
     When you run a seed folder by itself like this, put the repository root on the classpath too, so `/stdlib/...` is found. Without it every program that needs the standard library fails the same way under both compilers, and the comparison "passes" having compared nothing: count how many programs compiled successfully.
5. `./gradlew installDist`, then build something large with it (Marshmallow, Harmonic Foundry) and run its self-tests.

The fixed-point run alone is not enough: it only exercises the code paths the compiler uses on itself. A helper that the module classes call but that was not `pub` passed it and failed on 25 of the examples.

`run_selfcompile_stage2`, `run_selfcompile_stage3_prep` and `run_selfcompile_cli_prep` in `Driver.hotc` merge the compiler's source files by name. When a file is added to `selfhost/`, add it to those three lists (they were missing `Spans.hotc`, `Unused.hotc` and `Analyze.hotc` until 2026-11-27, which is why they stopped producing `SelfhostCLI.class`).


## The compiler's source files

`parser/`, `checker/`, `codegen/` and the `Driver*.hotc` files in `selfhost/` are each one module (one `impl` for the parser, checker and code generator) spread over several files, so no file is thousands of lines long. The header of `Parser.hotc`, `Checker.hotc`, `Codegen.hotc` and `Driver.hotc` lists what is where. When you add a file to any of them, add it to the matching `merge_*_sources` function in `DriverSources.hotc`, or the self-compile will not see it.
