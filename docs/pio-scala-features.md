# pio-scala: opportunities

## Goal and positioning

`pioarduino-vscode-ide` is already a mature extension:

- PlatformIO Core installation
- Projects and environments
- Tasks and PIO Home
- IntelliSense backends
- Serial workflows
- Testing and debugging integrations


The Scala.js extension should complement that work incrementally rather than
trying to reproduce the whole extension before it is useful.

We aim to complement the existing pio extension:
- make `platformio.ini` actionable with code lenses
- run the PlatformIO CLI with the right project and environment, and 
- present results through standard VS Code features. 

## What is implemented today

These are current capabilities, not a claim of feature parity:

| Capability               | Current behavior                                                                                                                                                                                                                                                                          |
| ------------------------ | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Build command            | `pio-scala.buildProject` locates workspace `platformio.ini` files and runs `pio run` in a visible terminal.                                                                                                                                                                               |
| `platformio.ini` outline | A document-symbol provider parses section headers and exposes them in VS Code's Outline view. The parser has MUnit coverage.                                                                                                                                                              |
| Environment code lens    | Each `[env:...]` section gets a **Write Filesystem** lens. It runs `pio run --environment <env> --target uploadfs` as a VS Code process task, passing arguments separately rather than interpolating them into a shell command. An extension-host test checks the lens and its arguments. |
| Packaging                | `sbt pkg` builds and stages the extension, then produces a VSIX under `out/`. `sbt i` packages it and installs the generated VSIX with the `code` CLI.                                                                                                                                    |

## Where to add value

### 1. Make the whole build loop environment-aware

Extend the existing actions into a consistent workflow for each environment:
Build, Upload, Write Filesystem, Clean, and Monitor. Offer a project/environment
picker when the workspace contains multiple projects, and show the selected
environment in the status bar or a project view. Keep the existing direct CLI
path available for users who already have `pio` installed.

Prefer VS Code Tasks for long-running actions so users get visible output,
cancellation, task history, and problem matchers. A failure should leave enough
context to diagnose the CLI command and project directory.

### 2. Turn configuration editing into guided development

Build on the section outline with:

- schema-based completion and hover for `[platformio]` and `[env:...]` options;
- diagnostics for invalid or unknown settings and malformed sections;
- completions for boards, frameworks, serial ports, and common upload options;
- code actions for safe fixes, such as selecting a configured environment or
  correcting a known option spelling.

Use PlatformIO's own configuration/CLI APIs where possible. Do not silently
rewrite `platformio.ini`; show a proposed edit and let the user apply it.

### 3. Add helpful automation, with clear controls

Offer optional pre-build checks for a missing CLI, an invalid configuration, a
missing environment, or unavailable packages. Debounce configuration-change
events and refresh only the affected project. Automatic index rebuilds should
be configurable and report progress; firmware upload should always remain an
explicit user action.

### 4. Bring results into VS Code

Parse structured CLI output where available and map errors to diagnostics and
source locations. Add a VS Code Testing API provider for PlatformIO tests, and
use task problem matchers for build output. This would make failures
navigable instead of leaving users to search a terminal log.

### 5. Integrate embedded-device workflows

After build/task support is stable, add a per-project serial-port picker,
serial monitor controls, and safe monitor coordination around upload/erase.
Keep debug support behind the existing companion-extension boundary rather
than reimplementing a debugger. Treat PIO Home as an optional integration,
not a prerequisite for the core build workflow.

### 6. Offer IntelliSense as an optional layer

Support cpptools and clangd without making either mandatory. Generate or
refresh the appropriate PlatformIO metadata, notify the selected backend, and
explain missing dependencies. Handle ESP-IDF and Arduino-specific compile
flags only where the actual build database requires it.

## Suggested order

1. **Harden the current slice:** test project discovery, multiple projects,
   missing `pio`, environment names, and task-start failures on supported
   platforms.
2. **Complete the environment workflow:** add Build/Upload/Clean/Monitor
   actions and expose tasks through VS Code's task UI.
3. **Improve `platformio.ini`:** add linting, completion, hover, and safe code
   actions alongside document symbols and the existing filesystem code lens.
4. **Improve feedback and automation:** add problem matchers, Test Explorer,
   opt-in configuration-triggered refresh, and project health checks.
5. **Add optional integrations:** IntelliSense backends, serial-port
   coordination, and debug/Home integrations.

## Design principles

- Prefer typed Scala.js facades and the `com.ecofunctor.vsc` library;
  isolate dynamic JavaScript interop at the VS Code boundary.
- Use VS Code's native Tasks, Outline, Diagnostics, CodeLens, and Testing APIs
  instead of building parallel UI .
- Keep project/environment selection explicit in multi-root workspaces.
- Make background work cancellable, debounced, and visible to the user.
- Avoid implicit uploads, configuration rewrites, or Core replacement. Add
  managed Core installation only as an optional, clearly explained path.
- Reuse PlatformIO/pioarduino behavior where it is reliable; differentiate
  through modularity, predictable automation, and close VS Code integration.

The reference feature inventory remains in
[`pio-migration-inventory.md`](./pio-migration-inventory.md).

## Future work
For a jlc extension about hardware-software co-design:

The JLC extension would benefit indirectly by consuming better firmware-project information and workflows from it—without PIO Scala IDE knowing about JLCEDA, `.eprj3`, or schematics.

The highest-value enhancement would be a **stable, machine-readable firmware context API**. For a selected PlatformIO project and environment, expose things like:

- board, MCU, platform, and framework;
- source roots, compiler defines, include paths, and `compile_commands.json`;
- build status, diagnostics, and firmware artifact paths;
- selected environment and relevant upload/debug configuration.

Make it available to other VS Code extensions through a documented, versioned extension API or commands. The JLC extension could then use that context to associate schematic components and nets with the correct firmware target, or offer AI tools grounded in the actual build configuration.

After that, PIO Scala IDE could expose **structured build and diagnostic events** and, later, **serial/debug session information**. Those let the JLC extension correlate hardware context with build errors or runtime logs, while each extension remains independently useful.

I’d prioritize the context API first, then build/diagnostic events. Keep the interface generic and read-only; let the JLC extension decide how to use the data. That complements the separation described in `jlcVscode.md` without coupling the two extensions.