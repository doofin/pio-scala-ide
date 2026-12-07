# Initial clangd Integration Experiment

## Goal

Check whether a real PlatformIO-generated `compile_commands.json` gives clangd
enough information for useful diagnostics and code navigation.

PlatformIO remains responsible for compiling, linking, and uploading firmware.
clangd consumes the compilation database for editor features; it does not
replace the PlatformIO build toolchain.

## VS Code command

Use **pio-scala: Prepare PlatformIO Compilation Database for clangd** from the
Command Palette. The command selects a PlatformIO project and environment,
runs `pio run --target compiledb --environment <environment>`, and prepares a
clangd-specific copy at `.cache/clangd/compile_commands.json`. It keeps
PlatformIO's root `compile_commands.json` intact.
The processed database is specific to the selected environment; run the
command again after switching environments so clangd does not keep using
stale compiler flags or toolchain paths.

The post-processing converts shell command strings to argument arrays,
absolutizes source and include paths, resolves bare compiler names from
PlatformIO packages, and adds entries for uncovered project C/C++ files.
When the clangd extension is installed, the command sets its compilation
database and cross-compiler query arguments, then requests a clangd restart.
Without that extension, it still prepares the database and reports that
clangd must be installed.

The integration test `ClangdImportTest` checks both the processor and the
PlatformIO-generated output. It checks whether `clangd` is available on `PATH`
before invoking it; if it is missing, the test logs a skip message. When
available, it verifies clangd loaded the processed database and selected its
PlatformIO compile command. It accepts clangd diagnostics from target headers
so those compatibility issues are reported without making database-loading
verification flaky. A separate ESP32-C3 check also verifies clangd selects the
RISC-V PlatformIO compiler for `bleKbTouch.cpp`.

The VS Code extension-host test installs
`llvm-vs-code-extensions.vscode-clangd`, prepares a small temporary
PlatformIO project, then verifies `vscode.executeDefinitionProvider` resolves
a function call to its definition in a header. It skips with a log message if
the extension or `clangd` executable is unavailable.

## Try it with the reference project

The repository includes a PlatformIO test project at
[`src-ref/32f401`](../src-ref/32f401), with the `blackpill_f401ce` environment.
Run the following from that project directory:

```sh
pio run --target compiledb --environment blackpill_f401ce
```

Confirm that `compile_commands.json` was created in the project directory.
Inspect a few entries and check that:

- `file` and `directory` identify the expected source files and valid paths.
- The command or arguments include the selected environment's defines and
  include directories.
- The compiler executable is present and points to the PlatformIO toolchain,
  or can be resolved from the PlatformIO packages directory.

If the target fails or produces no database, record the PlatformIO version,
environment, command output, and generated files before investigating clangd.

## Check clangd's view of the project

Install clangd and check its version:

```sh
clangd --version
```

From the project directory, ask clangd to analyze a source file using the raw
PlatformIO database:

```sh
clangd --check=src/main.cpp --compile-commands-dir="$PWD" --log=verbose
```

Review the log to see whether clangd found the database and selected the
expected compile command. If clangd cannot query the PlatformIO compiler for
built-in headers, repeat the check with `--query-driver` set to match the
actual compiler executable path shown in the database. For example:

```sh
clangd --check=src/main.cpp \
  --compile-commands-dir="$PWD" \
  --query-driver="/absolute/path/to/.platformio/packages/toolchain-*/bin/*" \
  --log=verbose
```

Use the real PlatformIO package location on the machine; the path above is
only a placeholder. Keep the glob quoted so the shell does not expand it
before clangd receives it.

After running the VS Code command, use the processed database instead:

```sh
clangd --check=src/main.cpp \
  --compile-commands-dir=.cache/clangd \
  --query-driver="/absolute/path/to/.platformio/packages/toolchain-*/bin/*" \
  --log=verbose
```

`clangd --check` is a useful first check for parsing and diagnostics. To assess
navigation, open the project in VS Code with the clangd extension installed
and check go-to-definition and hover on representative project and framework
symbols.

## What to record

For each attempt, note the PlatformIO and clangd versions, environment, exact
commands, and whether the result changed after adding `--query-driver`. Record:

- Whether clangd selected the correct compilation database entry.
- Whether project, framework, and toolchain headers resolve.
- Whether diagnostics are useful, and any important differences from
  `pio run`.
- Whether navigation works for project code and framework/library code.
- Any unsupported compiler flags, unresolved paths, or files without a
  matching database entry.

Separate database problems from clangd limitations. For example, a missing
compiler path or relative include path is a database issue; an unsupported
target-specific flag may be a clangd compatibility issue. Check actual build
errors with `pio run`—clangd diagnostics are editor feedback, not a substitute
for PlatformIO's build result.

## Decision after the experiment

Proceed with integration if clangd can use the generated flags and resolve
the important headers and symbols for the target project. If it cannot, first
identify the smallest database adjustment or clangd option that addresses the
observed issue. Defer broad fixes for other frameworks and platforms until
there is a representative project demonstrating the need.

If proceeding, keep the implementation modular:

- Isolate the PlatformIO command that generates the compilation database.
- Keep any database normalization in a separately testable component.
- Keep VS Code clangd settings and restart notifications behind a separate
  integration boundary.
- Do not mix clangd setup with PlatformIO build, upload, or diagnostic parsing.
- don't use the flag. just check if clangd exists before that test(if not,simply skip the test via if condition and print skipped due to missing clangd)

## Current smoke-test result

On the `32f401` reference project, PlatformIO generated the database and
`pio run --environment blackpill_f401ce` built successfully. clangd initially
could not find the standard `<algorithm>` header; adding the cross-compiler
query path exposed a further diagnostic, `"GCC version 6.3 or higher is
required"`, from an included header. This is a clangd/toolchain compatibility
issue, not a PlatformIO build failure. Keep it visible when assessing whether
clangd diagnostics are reliable for this target; the current import command
does not suppress or rewrite that diagnostic.

On `src-ref/ESP32C3demo` (`esp32c3-vibevk1`), clangd's synthetic command for
`bleKbTouch.h` initially selected only C built-in include paths, even with the
correct RISC-V query driver. Explicitly marking synthetic headers as C++ when
their template command is C++ makes clangd load the compiler's C++ standard
library paths, including `<algorithm>`. The C3 integration test checks the
header directly to prevent this regression.

## First phase
Implemented pio-scala: Prepare PlatformIO Compilation Database for clangd. It runs PlatformIO’s compiledb target, writes a normalized clangd copy to .cache/clangd/compile_commands.json while preserving the original.