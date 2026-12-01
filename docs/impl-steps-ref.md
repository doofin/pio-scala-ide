# pioarduino IDE migration steps
This is a reference for the implementation steps. we may not strictly follow it. the actual implementation steps is impl-pio.md


Implement the migration in small, testable slices. The feature inventory is in
[pio-migration-inventory.md](./pio-migration-inventory.md). Keep reusable
PlatformIO functionality in the library project and the VS Code `activate`
entry point in the separate extension project.

## 1. Set the integration boundary

- Identify which PlatformIO operations can be delegated to
  `pioarduino-node-helpers` and which need Scala.js implementation.
- Add or refine typed facades for the required Node helper and VS Code APIs;
  avoid spreading dynamic JavaScript values throughout the Scala code.
- Decide where extension settings and VS Code manifest contributions live,
  and map each registered command to its implementation.
- **Done when:** the extension and library still compile independently, and
  the extension has one activation export.

## 2. Establish extension lifecycle and core setup

- Implement activation/deactivation, shared context, disposable registration,
  and readiness context keys.
- Add environment setup, Core version/configuration checks, installer progress,
  persisted installer locking, Python prompting, upgrade commands, and
  actionable failure reporting.
- Support starting without a PlatformIO project so users can install Core or
  open PIO Home.
- **Done when:** extension-host tests cover activation, no-project startup,
  installation success/failure, and disposal.

## 3. Discover projects and support `platformio.ini`

- Detect PlatformIO projects in single- and multi-root workspaces; persist the
  selected project and environment per project.
- Implement project switching and configuration-change handling, including
  validation before switching and safe cancellation of stale asynchronous work.
- Add diagnostics, schema-based completions and hover, plus serial-port and
  baud-rate completions for `platformio.ini`.
- **Done when:** tests cover project selection, multiple environments,
  malformed configuration, and the principal completion/diagnostic cases.

## 4. Migrate project indexing and the cpptools backend

- Connect project activation/configuration changes to the helper's index
  rebuild lifecycle and expose progress, cancellation, and errors.
- Implement cpptools backend selection, default settings, missing/conflicting
  extension warnings, and rescan notification.
- Add project/environment status-bar selection and a command to rebuild the
  index.
- **Done when:** opening a project and changing its environment produces a
  usable cpptools configuration and the backend is notified to rescan.

## 5. Add project tasks and core workflows

- Load default and environment-specific tasks; show them in a project task
  view and register a VS Code task provider.
- Implement build, upload, upload-and-monitor, clean, test, and monitor
  commands, including task refresh and multi-environment display.
- Handle task completion, output, cancellation, and errors without leaving
  stale tree views or subscriptions.
- **Done when:** extension-host tests can enumerate and run representative
  tasks for default and named environments.

## 6. Add serial-port selection and coordination

- Support Auto, detected, and user-entered ports; persist selection per
  project and pass it to the relevant tasks.
- Implement upload/erase port ownership, the `onWillUpload` wait barrier, and
  `onDidUpload` completion events.
- Add optional serial-monitor close/restore behavior and optional ESP Crash
  Decoder integration.
- **Done when:** tests verify selected-port propagation, task coordination,
  failure behavior, and upload lifecycle events.

## 7. Implement Test Explorer integration

- Discover test suites from PlatformIO CLI JSON output and group them by
  environment.
- Run selected suites, map suite/case outcomes and source locations into VS
  Code's testing API, and surface CLI output and errors.
- **Done when:** extension-host tests cover discovery, pass/fail/skip/error
  results, selection/exclusion, and cancellation.

## 8. Add clangd and ESP-IDF support

- Generate and post-process `compile_commands.json`; implement portable shell
  tokenization, compiler resolution, include-path normalization, and missing
  file entries.
- Configure clangd path/arguments and watch database changes.
- Add ESP-IDF/Arduino-specific include handling only where required by observed
  compile commands and project types.
- **Done when:** focused tests cover Windows/POSIX tokenization, paths,
  representative ESP-IDF and Arduino projects, and clangd restart behavior.

## 9. Migrate PIO Home and navigation UI

- Implement the Home server lifecycle and webview, including theme/start route,
  project/document navigation requests, and workspace-change cleanup.
- Add quick-access tree, configurable toolbar buttons, editor-title shortcuts,
  and command/menu enablement.
- **Done when:** integration tests verify Home commands and project/document
  navigation, and all registered views/commands are declared in the manifest.

## 10. Migrate remaining integrations and UX

- Add debug-extension activation, assembly/disassembly/memory language assets,
  terminal helpers, startup behavior, and relevant configuration settings.
- Add coexistence/conflict warnings and `.ino` guidance; keep optional
  companion extensions optional.
- **Done when:** every shipped command, view, setting, language, and activation
  condition has a corresponding implementation or is explicitly out of scope.

## 11. Verify packaging and end-to-end behavior

- Run Scala.js compile and unit tests through Metals, plus the VS Code
  extension-host integration tests.
- Build/package the extension and verify manifest paths, bundled resources,
  helper dependencies, and activation from a clean install.
- Smoke-test a no-project window and a real PlatformIO project on supported
  operating systems; document any remaining behavioral differences.
- **Done when:** a packaged extension activates cleanly and the migrated
  workflows pass their focused tests.