# pioarduino IDE migration inventory

This document inventories the user-facing functionality and supporting
components in [`src-ref/pioarduino-vscode-ide`](../src-ref/pioarduino-vscode-ide)
that should be considered when migrating the extension to Scala.js. It is an
inventory, not a commitment to reproduce every implementation detail: preserve
the behavior that is in scope, and use the existing Scala.js VS Code facade and
helpers where they fit.

## Current target-project baseline

The Scala project already demonstrates extension activation, commands, status
bar items, quick picks, webviews, file/network/process helpers, language-client
integration, and test infrastructure. These are reusable foundations, but the
PlatformIO-specific project, installer, task, IntelliSense, and Home behavior
below still needs to be designed and migrated. Keep the extension entry point
in `src/extension/com/ecofunctor/vsc/extensionMain.scala`; place reusable
PlatformIO functionality in the library project rather than adding a second
extension activation export.

## Feature and component inventory

| Area | Reference implementation | Behavior to migrate |
|---|---|---|
| Extension lifecycle and shared state | `src/main.js`, `src/utils.js`, `src/constants.js` | Activation/deactivation, command and event registration/disposal, project/core context keys, configuration access, environment/proxy/PATH setup, error reporting, conflict warnings, platform detection, and the public upload lifecycle events (`onWillUpload` / `onDidUpload`). Preserve the `onWillUpload` wait-until barrier so other extensions can release a serial port before upload. |
| Core installation and upgrade | `src/installer/manager.js`, `src/installer/python-prompt.js` | Check and install the required pioarduino Core/Python components; prompt for Python where needed; honor built-in/development Core settings and custom package sources; report progress; serialize concurrent window installation with a persisted lock; clean up and offer reload after installation. |
| Project discovery and selection | `src/project/helpers.js`, `src/project/manager.js` | Find `platformio.ini` projects in the workspace, track the selected project/environment, switch projects safely, support multiple workspace folders, persist per-project selection, and optionally follow the active editor. Validate configuration before switching. |
| Project configuration editor support | `src/project/config.js` | Lint `platformio.ini` into VS Code diagnostics; provide schema-based option completions and hover documentation; complete typed values, serial ports, and baud rates; link platform/library values to the PlatformIO Registry. |
| IntelliSense and index generation | `src/intellisense.js`, `src/shellTokenize.js`, `src/constants.js`, `docs/intellisense.md`, `docs/intellisense-pipeline.md` | Select cpptools or clangd; apply backend settings and detect missing/conflicting extensions; trigger/rebuild indexes through the matching PlatformIO CLI command. For clangd, normalize `compile_commands.json` (tokenize commands per OS, resolve compiler paths, absolutize include paths, add required ESP/Arduino/IDF includes and uncovered-file entries), configure clangd path/arguments, watch generated databases, and restart/rescan the backend. Handle ESP-IDF and Arduino-as-IDF cases as well as ordinary PlatformIO projects. |
| Tasks, build, upload, and test | `src/project/tasks.js`, `src/project/task-tree.js`, `src/project/tests.js` | Load default and environment-specific tasks; expose a VS Code task provider and a task tree; support build/upload/upload-and-monitor/clean/test/monitor commands; lazy-load environment tasks; run PlatformIO tests in Test Explorer and map suite/case outcomes, output, source locations, cancellation, and errors. |
| Serial port and monitor coordination | `src/project/tasks.js`, `src/project/config.js`, `src/utils.js`, `src/main.js` | Let users select Auto, detected, or custom upload/monitor/test ports and persist the choice per project. Pass the port to relevant CLI tasks; coordinate port-owning upload/erase tasks with subscribers; optionally close and restore monitors around tasks; integrate with the optional ESP Crash Decoder monitor. |
| Project/task UI and quick access | `src/views/quick-access-tree.js`, `src/toolbar.js`, `src/project/task-tree.js`, `package.json` | Contribute the activity-bar container, quick-access and task views, configurable status-bar toolbar buttons, environment/port switchers, editor-title shortcuts, and command/menu enablement based on project/core readiness. |
| PIO Home webview | `src/home.js`, `src/main.js` | Start/shut down the local Home server; create/reveal/dispose the webview panel; pass theme, workspace, port, and start route; bridge Home requests to VS Code to open projects/documents and list project directories; handle workspace changes and macOS keyboard/clipboard forwarding. |
| Debugging and language assets | `src/main.js`, `syntaxes/`, `package.json`, dependency `pioarduino-vscode-debug` | Activate/deactivate the debug integration and contribute the assembly, disassembly, and memory-view language IDs, grammars, and configuration. Treat the debug extension as an integration boundary rather than reimplementing its debugger internals. |
| Miscellaneous UX and metadata | `src/misc.js`, `src/terminal.js`, `src/project/manager.js`, `package.json` | Handle coexistence with the official PlatformIO extension, incompatible IntelliSense extensions, `.ino` guidance, CLI terminal creation/upgrade commands, optional startup Home, recommendations, activation conditions, settings, views, menus, and command declarations. |

## Suggested migration sequence

1. **Extension shell and metadata** — define the Scala extension entry point,
   activation/deactivation and disposal model, configuration keys, commands,
   views, and context keys. Keep the library project free of the extension's
   top-level `activate` export.
2. **Core and project foundation** — wrap the pioarduino node-helper/Core
   operations behind typed Scala.js facades; implement installation progress,
   project discovery, project/environment state, and `platformio.ini`
   validation.
3. **Project workflow** — migrate task loading/tree/provider, build/upload/test
   commands, serial-port selection and coordination, and the IntelliSense
   rebuild lifecycle. Test each CLI boundary independently.
4. **IntelliSense backends** — bring up cpptools first, then clangd processing
   and ESP-IDF-specific behavior. Port shell tokenization and path handling
   with Windows, macOS, and Linux cases covered.
5. **Supporting UI and integrations** — add PIO Home, quick access, toolbar,
   debug integration, language grammars, and optional companion-extension
   behavior as separate components.

## Cross-cutting requirements

- Preserve asynchronous cancellation, progress/error reporting, and disposal
  of VS Code resources when the active project or workspace changes.
- Keep project-scoped state separate from global settings, and support
  multi-root workspaces and projects with multiple environments.
- Avoid shell-string execution where argument arrays are available; retain
  platform-specific path and command-line behavior where the reference needs
  it.
- Keep optional integrations optional: missing cpptools/clangd/debug companion
  extensions should produce an actionable message, not prevent core project
  functionality from activating.
- Add focused extension-host tests for VS Code UI/task APIs and unit tests for
  parsing, path normalization, project selection, and task/result mapping.

## Reference test coverage

The reference has Jest tests alongside installer, project, IntelliSense, and
shell-tokenizer modules (`src/**/*.test.js`). Use those cases as behavioral
references when choosing migration tests; do not mechanically port JavaScript
test structure into Scala.
