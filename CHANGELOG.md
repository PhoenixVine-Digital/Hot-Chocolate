# Changelog

The version number is in [VERSION](VERSION) and covers the compiler, the standard library, the IntelliJ plugin
and the Gradle plugin. Releases are tagged `v<version>`. One exception: the installer keeps naming its copy of the
Gradle plugin `0.1.0`, because projects made from an installed HotChocolate ask for that name. While the number starts with 0, a minor release
(0.2 to 0.3) may refuse code that used to compile.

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
