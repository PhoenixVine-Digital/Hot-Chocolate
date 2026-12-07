# Overloading

**All four steps are built (2026-12-06): methods, static methods, free functions, one name for the stdlib maths families, and editor support.** The rest of this note is the design it followed.

How it works: before registration, `resolve_overload_names` (`selfhost/codegen/CodegenProgram.hotc`) gives each member of a set an internal name made of its parameter types (`button~String,Int`, static `button~s~String`); `resolve_fn_overload_names` does the same for free functions. For each call the checker picks a member (`pick_overload`, `selfhost/checker/CheckerFns.hotc`) and records the rewritten call in the same table UFCS uses, which the code generator already reads. A name with one method is untouched. Stack traces and Java callers see the internal names.

Refused for now: generic functions and methods; annotated, `@must_use`, `@dev`, `@deterministic` and `@gpu` functions; `main`; named arguments; methods of generic types; interface methods; annotated methods; `toString`/`equals`/`hashCode`/`hash`/`eq`/`compare`/`close`/operator names; method references to an overloaded name; `?.` calls; calls from inside a method of a generic type (the code generator copies those bodies itself).

The maths names (`abs`, `min`, `max`, `clamp`, `sqrt`, `sin`, `cos`, `tan`, `acos` in `math`; `sign`, `atan2`, `pow`, `exp` in `mathx`) step aside for a program's own function of the same name (`drop_shadowed_math_names`, `selfhost/Driver.hotc`). Left typed on purpose: `floor`/`ceil`/`round` (`floor_int` answers an `Int`, `floor_double` a `Double`) and `wrap_int`/`wrap_float` (they take different things).

In the editor (`hc-intellij-plugin/src/main/hotc/Overloads.hotc`): go to declaration picks the member by argument count, then by the argument types it can infer, and offers every member left when it cannot decide; Ctrl+P lists them all; argument-name hints follow the member chosen; rename renames the whole set together; change signature leaves undecided calls alone. Not done: the hover text still shows the first declaration of the name in the file.

## Where things stood before step 1

- Two free functions of one name: rejected ("duplicate function").
- Two methods of one name on a type: rejected since 2026-12-06 (before that, the second silently replaced the first). The same for a static and an instance method that the JVM would see as one.
- `extern class` members overload already, because the Java class does. The checker picks by argument count and type names.
- HC has no default parameter values. It does have named arguments.

## What it would buy

- One name for the same operation on different types: `abs(x)` instead of `abs_int` / `abs_float` / `abs_long` / `abs_double`.
- Optional arguments without default values: `Thing::new()` and `Thing::new(capacity)`.

If the second is most of what is wanted, **default parameter values** may be the better feature: one function, one body, no choosing between candidates. Worth deciding before building either.

## Proposed rules (deliberately strict)

1. An overload set is a free function name, or a method name on one type.
2. Members differ in parameter **count**, or in at least one parameter's **exact type**. A result type never distinguishes them. `&T` and `T` do not distinguish them.
3. A call picks the one member whose parameter count matches and whose every parameter type equals the argument's type. No conversions, no "most specific" ranking. None: an error listing the candidates. More than one: an error.
4. Not allowed in an overload set (a compile error at the declaration): generic functions, and for a free function, being passed as a value or used as a method reference by its bare name.
5. An argument whose type is not known without the target (an untyped lambda, `None`, an empty array) can only be used when the count alone already picks one member.
6. A name that is not overloaded behaves exactly as today. This is the important one: no existing program changes meaning.

Interfaces: a method of an overload set cannot implement an interface method in the first version.

## How it would be built

**Rename before the checker and code generator see it.** A pass over the merged program finds overload sets and renames each member (`abs$Int`, `abs$Double`). Calls are rewritten once their argument types are known. The JVM names stay distinct, and the code generator needs no notion of overloading.

The catch is that second half: argument types are known inside the checker, and today the checker does not write its conclusions back into the syntax tree. The code generator infers types again on its own (about three dozen places there look functions up by name). Two options:

- **The checker records each overloaded call's choice** (keyed by the call's position), and the code generator reads it. One decision, made once. Preferred.
- The code generator repeats the choice. Two copies of the rules that must never disagree. Rejected.

So the first task is the recording mechanism: does every call node have a stable identity both stages see, including calls produced by desugaring and by generic instantiation? That needs a spike before any estimate.

## Also affected

- Java callers would see the mangled names. If overloads should look like Java overloads from outside, emit the plain name when the descriptors differ, and mangle only internally.
- Editor: resolve, completion, parameter info, rename and find usages each assume one declaration per name.
- `hc doc` anchors.
- Hot reload and `.hcsrc` bootstrap programs: unaffected if rule 6 holds.

## Suggested order

1. Decide between overloading and default parameter values (or both, defaults first).
2. Spike the checker-records-the-choice mechanism.
3. Methods and static methods first (no UFCS or function-value questions), free functions second.
