# implementation notes for pio-scala-ide

This document outlines the implementation notes and steps for migrating the existing `src-ref/pioarduino-vscode-ide/` project to the new `pio-scala-ide` extension written in Scala.

our project name is pio-scala, so each command should prefix with pio-scala 

principles:
- use metals mcp 
- use com.ecofunctor.vsc libraries whenever possible
- pio test project is src-ref/32f401

## basic features and steps
1st step: 
- analyze the existing code under src-ref/pioarduino-vscode-ide/ and write down the key functionalities and components that need to be migrated to pio-scala-ide in a new document.
- [x] first MVP should be able to build the pio project. assuming pio command-line is already installed and available. the reference pio project is src-ref/32f401. Use **pio-scala: Build PlatformIO Project**; it finds `platformio.ini` in the open workspace and runs `pio run` in a VS Code terminal.
- [x] implement document symbol provider for platformio.ini(in a new file). for now, only like this [env:blackpill_f401ce] and [platformio] (sections within square brackets). Added a Scala unit test for supported sections and their ranges.
. also write a scala unit test for it.
- [x] implement code lens for platformio.ini sections, to upload filesystem images when the section starts with [env:...]. Also add an integration test for it.
- [x] think how we can complement/improve over the existing pioarduino-vscode-ide, like more automation, more features, better integration with VS Code,etc. write a new doc, mentioning already implemented features(code lenses, document symbol provider, etc): [pio-scala product opportunities](./pio-scala-product-opportunities.md).

2nd step:
- let users setup a shortcut to quickly open platformio.ini file
- able to quickly setup the default environment via quick pick. show the current default environment in the status bar. when clicked, allow the user to change the default environment.
- map error messages from the PlatformIO CLI(like the LOC of the error of the source file) to VS Code diagnostics immediately
- [x] introduced an error in `src-ref/32f401-err`; `pio run` reports `src/main.cpp:21:2`, and the build task now maps GCC errors to VS Code diagnostics using the PlatformIO matcher.
- [x] focus to the first build error in the diagnostics list after the build task completes, open its source file, and move the cursor to the error location.
- focus to the first error in file only work after some delay or after several build task executions. add debug logs to help and fix.
- make the specfic errs in the task output stand out, so users can quickly identify and address them(with a dialog, a persistent notification, etc?), or don't let the task output scroll past the error message.
- use vsc progress notifications api to show the progress of long-running tasks like build, upload, and write filesystem actions.
- [x] make `scala-pure` a separate sbt project under `src/main/scala-pure`; its parser tests pass with `sbt test`.
- write filesystem: shall we build the filesystem first and then write the filesystem?
- [x] add `buildfs` before `uploadfs` and change the code lens to **Build & Write FS**.
- [x] add a bottom-right status bar item showing `pioScala: <current default environment>`; clicking it lets users choose an environment and updates `platformio.ini`.
- is npm test ok? run `npm test` to see
- [x] make the Mocha facade more complete with assertions, etc, and use mocha for integration test of pioDiagnostics
- [x] add a code lens "upload & monitor" for sections starting with [env:...] in platformio.ini
- [x] add an button "open platformio.ini" at the top of the quick pick(triggered by the status bar item)
- [x] let upload & monitor also jump to the error location in the source file
- DiagnosticCollection + Custom Execution / Output Parsing (Most Flexible)

- Instead of relying on VS Code's regex matcher, create a vscode.DiagnosticCollection, run your command (or hook into CustomExecution), parse stdout/stderr with your own Scala regexes, and push vscode.Diagnostic objects directly to the Problems panel.

3rd step:
- code style: avoid putting vars in objects; prefer using vals or class instances to manage state
- add a status bar item for upload & monitor for current default environment. use a down arrow icon.
- add a sbt command `sbt i` to package extension and install. sth like sbt pkg; code --install-extension out/pio-scala-ide-0.0.1.vsix

Implemented: `sbt i` runs the packaging task, derives the VSIX filename from `package.json`, and installs it using `code --install-extension`.
- [x] run upload and monitor as one `pio run -e <env> -t upload -t monitor` process so the serial monitor is ready immediately after upload.
- [x] use VS Code's `$gcc` task matcher to publish compiler errors and focus the first project error while the combined task continues running.
- refactor the code about onDidChangeDiagnostics
- [x] use `test-res/` fixtures for the 32F401 integration tests where available
- DRY: code about error focusing seems to be repeated. think how to unify. remember functional programming principles.
- manual testing is all ok. run `npm test` to fix the integration tests or simplify them
- [x] add shortcut for triggering upload & monitor. use f5 as the keybinding default.

## clang/clangd related:
- investigate how to support clang to replace cpptools.does the original pio extension support it well?
- estimate the effort 
- note that actual compilation is done via pio, not clang. so clang/clangd would mainly be used for diagnostics and code navigation
- don't calculate the time.think how to partition the work 
- think about how to design the integration test for clang/clangd support. This is critical for AI to work on this feature.
- consider first step of testing: let pio to generate the compilation database (compile_commands.json) and run clang/clangd with it to see if there are any issues. don't worry about full integration yet. remember modular code design. write a new documentation `clang-integration.md` for this purpose.
- run some commands to test it
- now, implement vsc command to trigger clang/clangd import of the compilation database. check the output in integration tests. remember to keep the code modular and maintainable. remember the information about the post processing of compilation database.
- add integration test to invoke the clang/clangd for the generated compilation database
- what's next? don't code yet . do we have intellisense support now? what remains to be done for features like code navigation, go to definition, etc
- seems not working for manual testing. add a new integration test for clang/clangd with clang extension "llvm-vs-code-extensions.vscode-clangd"
- sometimes got "In included file: 'algorithm' file not foundclang(pp_file_not_found)
Arduino.h(189, 10): Error occurred here"
- ok, try src-res/ESP32C3demo
- clang/clangd integration: many errors with PowerManagement.hpp. investigate this
- elaborate on your first option
- find references seem to not work for like, namespace PowerManagement, with clang/clangd.(no further investigation as it's clang/clangd issue)
- npm test has errs. investigate, show your plans, don't code yet. run `npm test` to see it first.(java.util.concurrent.TimeoutException: test timed out after 30 seconds, java.lang.IllegalStateException: Could not start PlatformIO: Error: spawn pio ENOENT)
- how to improve the stack traces for `npm test` so it points to scala source files? 
- upload & monitor seems not focusing to the first error. investigate it
- [x] add a basic C++ docstring template code action for methods and functions, using clangd-provided symbols
- do it, but keep it simple, generate only the basic docstring template, no parameters or returns.
- import the clangd compilation database after selecting and saving the default environment.
- when user picks a default environment(quick pick), trigger the import of the clangd
- after changing the default environment, upload and monitor is stale and still uses the previous environment. 
- [x] pio ini: enhance platformio.ini language support to add go to definition for environments


## other issues
- use combined upload & monitor request like `pio run -e <env> -t upload -t monitor` so we don't miss mcu startup logs. make sure focus to error works, and monitor behaves correctly.
- [x] fix GitHub Actions CI by publishing the pinned VS Code Scala.js utility dependency locally before compiling