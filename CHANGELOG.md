# Changelog

The version number is in [VERSION](VERSION) and covers the compiler, the standard library, the IntelliJ plugin
and the Gradle plugin. Releases are tagged `v<version>`. One exception: the installer keeps naming its copy of the
Gradle plugin `0.1.0`, because projects made from an installed HotChocolate ask for that name. While the number starts with 0, a minor release
(0.2 to 0.3) may refuse code that used to compile.

## 0.2.1 (unreleased)

- The type arguments of a declared type are checked: `var v: Vec<String> = vec_of(1);` is now an error (this may break code that compiled before).
- `use steam;`: Steam achievements, stats, overlay, cloud saves, rich presence, leaderboards, Workshop and controllers for games, through steamworks4j.
- A method named `wait`, `notify`, `notifyAll` or `getClass` that matches Java's (no parameters and no result, and so on) is refused with a message. It used to build, then fail as the program started.
- `use http;`: web requests that run on their own thread. Packaged games now include what `https` needs.
- `use discord;` (Discord status and join invites), `use modio;` (mods through mod.io), `use zip;`.
- `crash_offer`: asks the player whether to send the crash report to you.
- One map type, `HashMap<K, V>`, for any key. `HashMap<V>`, `IntHashMap<V>` and `HashMap2<K, V>` are older spellings of it and still work, and maps with `String` or `Int` keys list them in order. (An `impl` block of your own on the library's map is now written `impl HashMap<K, V>`.)
- A variant can be written with its enum, `Colour::Red`. Naming a variant that does not exist, or leaving out the values one holds, says so.
- `priv fn` makes a method callable only from its own type's methods.
- An enum whose variants all hold nothing is copied like a number: passing it to a function no longer moves it.
- A folder that fails to compile under `run` or `build` now reports `file:line:col`, like `check`.
- `check` and the editor now resolve modules as `run` does: `import module.*;`, module-qualified names and two modules each declaring the same name no longer fail under `check`. Messages from `run` and `build` no longer show internal names such as `toy_size`.
- Error messages name generic types as they are written (`Option<Int>`, not `Option$Int`).
- Modules: using another module's `fn`, `static`, `struct`, `enum` or `interface` that is not `pub` is now a compile error (this may break code that ran before: add `pub`). A file with no `module` line keeps nothing to itself. Fixed the crash when a module's own non-`pub` struct was used by its own function.
- Fixed: a function or global without `pub`, used from a method of a struct declared in another file of a module, crashed when run (`IllegalAccessError`).
- More checks and clearer messages: a declared type that a struct, enum or `Option` does not fit is now an error; a method used as a field, a misspelled enum variant, a closure kept in a variable and `pub` on a method each say what to do; a function that can fall off its end is reported at its last statement.
- `check` now reports what only failed later: a struct built without all its fields, a method `String` does not have, and a generic function given the wrong number of arguments (an empty `vec_of()` crashed the compiler). A function taking a `String` first can now be called on one.
- Syntax errors say what was expected, on the right line, and recognise habits from other languages (`let mut`, `elif`, `println!`, `func`, `:=`, `=>`).
- Errors: a misspelled variable, function, field or method gets a "did you mean"; "use of moved value" says which line moved it; a missing `match` arm is reported at the `match`; and writing `Enum::Variant` says how a variant is written.
- `hotc` on its own, and the "Hot Chocolate command prompt", now show the full list of commands, with examples.
- License: now GPL-3.0 with a runtime exception (programs written in Hot Chocolate stay their authors' own), replacing the Business Source License. 0.2.0 and earlier stay under the old one. See `LICENSE`, `LICENSE-EXCEPTION.md`, `TRADEMARKS.md` and `CONTRIBUTING.md`.
- Match guards (`pattern if cond => ..`) work in a `match` used as a value and in a match over a `dyn` interface, as well as in a statement match. A guarded arm does not count towards the match being complete, so a value match still needs an unguarded `_` arm. A name for the whole value (`x if ..`) is not available over a `dyn` interface.
- `Vec.sort()` is now stable (equal elements keep their order). For your own structs use `vec_sort` (they implement `Ord`) or `vec_sort_by` with a comparator, both from `use vecops;`; `sort()` on a Vec of anything `<` cannot compare now says so, instead of pointing into the library.
- Tutorial: `Result` values are built with `Ok { .. }` / `Err { .. }` (the qualified `Result::Ok { .. }` form is not valid), and the `@serializable` section is rewritten, since the feature works.
- The Windows installer now installs HotChocolate for the whole machine, into `Program Files` (Windows asks for an administrator), and carries a publisher, icon, license page and links. Uninstall a 0.1.x or 0.2.0 install first: it was per user, so the new one does not replace it.
- Packaging: `gameVendor`, `gameCopyright`, `gameDescription` and `gameAboutUrl` fill in a packaged game's program information.
- Packaging: `extra["gameIcon"]` is now applied to the `.exe`; before, every packaged program had the Java icon.
- Editor: match arms with `|` and guards parse in a `match` used as a value, and the name in `x if ..` resolves.

## 0.2.0 (12-9-26)

The first release recorded here. Earlier `v0.1.x` tags have only their commit history.

### May stop existing code compiling

- A function that returns a value must do so on every path.
- Only a `var` can be assigned again: not a `let`, a parameter, or a loop or pattern variable.
- A `&mut self` method, such as `push`, needs a `var`, an `&mut` parameter or `&mut self` to be called on.
  This is checked where the receiver is a plain name.
- Moving a value inside a loop is an error.
- A method taking bare `self` consumes it, the same as `own self`.
- Also refused now: duplicate parameter, field or variant names; undeclared types on locals, fields and type
  arguments; an `impl` whose signature differs from its interface's; `return null` from a function whose type
  is not nullable; `print` of a struct, enum or collection; `==` between unrelated types.
- `null` can only go where the type is `T?` (or a Java class): not into an ordinary variable, field,
  argument or element.
- A generic argument cannot be nullable (`Vec<String?>`); the compiler now says so and points to `Option<T>`,
  where it used to crash.
- Arguments to a method called through `dyn Interface` are now checked.
- Something that returns nothing, such as `print` or `push`, can no longer be used as a value.
- The `sets` module is gone. Use `HashSet` and `IntHashSet` from `collections`.

### Added

- `hotchocolate build <path> [folder]`, `--help` and `--version`.
- `run <path> -- args...`; `run` exits with the program's exit code.
- `value struct`.
- `+=`, `-=`, `*=`, `/=` and `%=`.
- `for x in` a `Vec`.
- `if` and `match` as values, with one expression in each branch.
- Your own declarations win over standard library names.
- Generic type arguments are inferred from where the result goes.
- `image` module (PNG saving), `asin`, and local time in `time`.
- `python tools/check_examples.py` compares every example with its expected output, and CI runs it.

### Fixed

- No false "use of moved value" after a `match` or `if let` branch that returns, or between branches.
- `==` and `!=` between different number types no longer produce a class the JVM rejects.
- A program with no `fn main` builds as a library.
- A bare `None` can be passed straight to a function or method.
- `build <path> app.jar` writes a runnable jar (the classes stay in `app.classes`).
- A program that declares a `module` with its own types now launches; its entry class joins the module.
- A bare `{ ... }` block inside a function is a scope of its own.
- Match arms can list several patterns with `|`, carry a guard (`Person { age } if age < 13 => ..`), and bind the whole value (`x if x > 100 => ..`).
- `Vec<T>::new()` (or `Vec::new()` where the type is declared) makes an empty Vec; `Vec.sort()` and `HashMap.insert` are new.
- `?` works on an `Option<T>` as well as a `Result`.
- `assert(cond)`, `assert(cond, "why")` and `panic("why")`.
- Number literals can use underscores (`1_000_000`) and binary (`0b1010`); `/* .. */` block comments nest.
- Destructors work: a `let` of a type with `fn drop(&mut self)` is dropped at the end of its block and before `return`, `break` and `continue`, unless it was moved away. `drop(x)` runs it early.
- An array can hold nullable elements: `[String?]`, `[null; 3]`, `["a", null]`.
